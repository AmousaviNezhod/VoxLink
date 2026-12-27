package com.example.core

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// Kotlin-side room member (mirrors native RoomMember)
data class NativeMember(
    val userId: String,
    val name: String,
    val isHost: Boolean,
    val isMuted: Boolean,
    val admin: Boolean = false
)

data class NativeDiscoveryRoom(
    val roomId: Long,
    val hostIp: String,
    val audioPort: Int,
    val roomName: String,
    val hostName: String,
    val participantCount: Int,
    val maxParticipants: Int,
    val roomFull: Boolean
)

data class NativeJoinRequest(
    val userId: String,
    val name: String,
    val hostIp: String
)

enum class RejectCode(val code: Int) {
    OK(0), ROOM_FULL(1), BANNED(2), KICKED(3), VERSION_MISMATCH(4), OTHER(5);

    companion object {
        fun from(code: Int) = entries.firstOrNull { it.code == code } ?: OTHER
    }
}

/**
 * Pure parser for the compact room-state wire format:
 * "userId\x1Fname\x1FhostFlag\x1FmutedFlag" per line. Malformed entries are
 * skipped, never thrown — a bad packet must not break the UI stream.
 */
object RoomStateParser {
    fun parseMemberLine(line: String): NativeMember? {
        val parts = line.split('')
        if (parts.size < 4) return null
        return NativeMember(
            userId = parts[0],
            name = parts[1],
            isHost = parts[2] == "1",
            isMuted = parts[3] == "1",
            admin = parts.getOrNull(4) == "1"
        )
    }

    fun parseAll(lines: Array<String>): List<NativeMember> =
        lines.mapNotNull { parseMemberLine(it) }
}

/**
 * Small stable JNI bridge to the native audio engine (libvoxlink.so).
 *
 * All real-time work lives in C++: Oboe streams, Opus codec, UDP transport,
 * jitter buffers. Kotlin only drives lifecycle + state flags and receives
 * throttled UI events (room state, speaking transitions, kick/ban, RTT).
 *
 * Callback marshalling: native invokes the static onNative* methods from
 * network/pump threads; this object forwards into StateFlows that Compose
 * collects on the main thread.
 */
object VoxlinkNative {

    private const val TAG = "VL/JNI-KT"

    init {
        System.loadLibrary("voxlink")
        nativeInit()
    }

    // ------------------------------------------------------------------
    // Room state (host + client): authoritative snapshot from native
    // ------------------------------------------------------------------
    private val _roomMembers = MutableStateFlow<List<NativeMember>>(emptyList())
    val roomMembers: StateFlow<List<NativeMember>> = _roomMembers.asStateFlow()

    // ------------------------------------------------------------------
    // Speaking transitions: (userId, speaking, level 0..1)
    // ------------------------------------------------------------------
    private val _speakingMap = MutableStateFlow<Map<String, Pair<Boolean, Float>>>(emptyMap())
    val speakingMap: StateFlow<Map<String, Pair<Boolean, Float>>> = _speakingMap.asStateFlow()

    // ------------------------------------------------------------------
    // Kick / ban / host-lost / join result events
    // ------------------------------------------------------------------
    private val _kickedEvent = MutableStateFlow<Boolean?>(null)   // true = banned
    val kickedEvent: StateFlow<Boolean?> = _kickedEvent.asStateFlow()

    private val _hostLostEvent = MutableStateFlow(0L)
    val hostLostEvent: StateFlow<Long> = _hostLostEvent.asStateFlow()

    private val _joinResult = MutableStateFlow<Pair<Boolean, RejectCode>?>(null)
    val joinResult: StateFlow<Pair<Boolean, RejectCode>?> = _joinResult.asStateFlow()

    private val _hostMuted = MutableStateFlow(false)
    val hostMuted: StateFlow<Boolean> = _hostMuted.asStateFlow()

    private val _pingMs = MutableStateFlow(-1L)
    val pingMs: StateFlow<Long> = _pingMs.asStateFlow()

    private val _discoveredRooms = MutableStateFlow<List<NativeDiscoveryRoom>>(emptyList())
    val discoveredRooms: StateFlow<List<NativeDiscoveryRoom>> = _discoveredRooms.asStateFlow()

    private val _joinRequests = MutableStateFlow<NativeJoinRequest?>(null)
    val joinRequests: StateFlow<NativeJoinRequest?> = _joinRequests.asStateFlow()

    fun clearKickedEvent() { _kickedEvent.value = null }
    fun clearJoinResult() { _joinResult.value = null }
    fun clearJoinRequest() { _joinRequests.value = null }

    // ==================================================================
    // NATIVE CALLBACKS (invoked from C++ on network/pump threads)
    // ==================================================================

    @JvmStatic
    fun onNativeRoomState(members: Array<String>) {
        _roomMembers.value = RoomStateParser.parseAll(members)
    }

    @JvmStatic
    fun onNativeSpeaking(userId: String, speaking: Boolean, level: Float) {
        val next = _speakingMap.value.toMutableMap()
        next[userId] = speaking to level
        _speakingMap.value = next
    }

    @JvmStatic
    fun onNativeKicked(banned: Boolean) {
        _kickedEvent.value = banned
    }

    @JvmStatic
    fun onNativeHostLost(closed:Boolean) {
        _hostLostEvent.value = System.currentTimeMillis() * (if(closed) -1 else 1)
    }

    @JvmStatic
    fun onNativeJoinResult(accepted: Boolean, reason: Int) {
        _joinResult.value = accepted to RejectCode.from(reason)
    }

    @JvmStatic
    fun onNativeHostMute(muted: Boolean) {
        _hostMuted.value = muted
    }

    @JvmStatic
    fun onNativePing(rttMs: Long) {
        _pingMs.value = rttMs
    }

    // ==================================================================
    // LIFECYCLE
    // ==================================================================

    fun start(host: Boolean, hostIp: String, audioPort: Int, userId: String, userName: String): Boolean {
        _joinResult.value = null
        _roomMembers.value = emptyList()
        _speakingMap.value = emptyMap()
        _pingMs.value = -1L
        _hostMuted.value = false
        _kickedEvent.value = null
        return nativeStart(host, hostIp, audioPort, userId, userName)
    }

    fun stop() = nativeStop()

    fun isRunning(): Boolean = nativeIsRunning()

    fun sendJoinRequest(roomId: Long) = nativeSendJoinRequest(roomId.toInt())
    fun sendLeave() = nativeSendLeave()

    // ==================================================================
    // TRANSPORT CONTROLS
    // ==================================================================

    fun setTransmitEnabled(on: Boolean) = nativeSetTransmitEnabled(on)
    fun setMuted(muted: Boolean) = nativeSetMuted(muted)
    fun setDeafened(d: Boolean) = nativeSetDeafened(d)
    fun setVoiceActivated(enabled: Boolean) = nativeSetVoiceActivated(enabled)
    fun setNoiseGate(threshold: Float) = nativeSetNoiseGate(threshold)
    fun setInputGain(gain: Float) = nativeSetInputGain(gain)
    fun setOutputRoute(route: Int) = nativeSetOutputRoute(route)
    fun setInputProcessing(aec: Boolean, ns: Boolean) = nativeSetInputProcessing(aec, ns)
    fun setQualityProfile(profile: Int) = nativeSetQualityProfile(profile)
    fun setRemoteMuted(userId: String, muted: Boolean) = nativeSetRemoteMuted(userId, muted)
    fun clearRemotes() = nativeClearRemotes()

    // ==================================================================
    // HOST ADMIN
    // ==================================================================

    fun setAnnounceInfo(roomId: Long, roomName: String, maxParticipants: Int) =
        nativeSetAnnounceInfo(roomId.toInt(), roomName, maxParticipants)

    external fun routePair(input:Int,output:Int)
    external fun frameStats():IntArray
    external fun recoverStreams()
    external fun peerIp(id:String):String
    external fun grant(id:String,on:Boolean)
    fun muteUser(userId: String, muted: Boolean) = nativeMuteUser(userId, muted)
    fun kickUser(userId: String) = nativeKickUser(userId)
    fun banUser(userId: String) = nativeBanUser(userId)
    fun setBanList(ids: List<String>) = nativeSetBanList(ids.toTypedArray())

    // ==================================================================
    // STATS
    // ==================================================================

    fun packetsLost(): Long = nativePacketsLost()
    fun inputLevel(): Float = nativeInputLevel()
    fun outputLevel(): Float = nativeOutputLevel()
    fun lastRttMs(): Long = nativeLastRttMs()

    // ------------------------------------------------------------------
    // Private native methods
    // ------------------------------------------------------------------

    private external fun nativeInit()
    private external fun nativeStart(host: Boolean, hostIp: String, audioPort: Int,
                                     userId: String, userName: String): Boolean
    private external fun nativeStop()
    private external fun nativeIsRunning(): Boolean
    private external fun nativeSendJoinRequest(roomId: Int)
    private external fun nativeSendLeave()

    private external fun nativeSetTransmitEnabled(on: Boolean)
    private external fun nativeSetMuted(muted: Boolean)
    private external fun nativeSetDeafened(d: Boolean)
    private external fun nativeSetVoiceActivated(enabled: Boolean)
    private external fun nativeSetNoiseGate(t: Float)
    private external fun nativeSetInputGain(g: Float)
    private external fun nativeSetOutputRoute(route: Int)
    private external fun nativeSetInputProcessing(aec: Boolean, ns: Boolean)
    private external fun nativeSetQualityProfile(profile: Int)
    private external fun nativeSetRemoteMuted(userId: String, muted: Boolean)
    private external fun nativeClearRemotes()

    private external fun nativeSetAnnounceInfo(roomId: Int, roomName: String, maxParticipants: Int)
    private external fun nativeMuteUser(userId: String, muted: Boolean)
    private external fun nativeKickUser(userId: String)
    private external fun nativeBanUser(userId: String)
    private external fun nativeSetBanList(ids: Array<String>)

    private external fun nativePacketsLost(): Long
    private external fun nativeInputLevel(): Float
    private external fun nativeOutputLevel(): Float
    private external fun nativeLastRttMs(): Long
}

