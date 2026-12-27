package com.example.viewmodel

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.NativeMember
import com.example.core.NativeDiscoveryRoom
import com.example.core.RejectCode
import com.example.core.VoxDiscoveryAppContext
import com.example.core.VoxlinkDiscovery
import com.example.core.VoxlinkNative
import com.example.core.VoxlinkService
import com.example.core.VoxlinkStore
import com.example.model.AudioOutputRoute
import com.example.model.AudioQuality
import com.example.model.AudioSettings
import com.example.model.MicState
import com.example.model.NetworkStatus
import com.example.model.Participant
import com.example.model.RoomConnectionState
import com.example.model.VoiceMode
import com.example.model.VoiceRoom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.security.SecureRandom
import com.example.core.RoomControl
import org.json.JSONObject
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll

enum class AppScreen {
    MAIN,
    CREATE_ROOM,
    JOIN_ROOM,
    VOICE_ROOM,
    SETTINGS
}

/**
 * Drives the native audio engine (libvoxlink.so) and keeps the exact UI
 * contract the preserved Compose screens expect: participants, discovered
 * rooms, PTT/continuous/mute/deafen, ping, snackbar.
 */
class VoxViewModel(application: Application) : AndroidViewModel(application) {

    private val context = application.applicationContext

    // Stable device identity (NOT ip-derived), generated once per install.
    val userId: String = VoxlinkStore.deviceId(context).take(16)

    private val avatarPalette = longArrayOf(
        0xFF8B5CF6, 0xFF38BDF8, 0xFF10B981, 0xFFF59E0B, 0xFFEC4899, 0xFFEF4444
    )
    private fun colorFor(id: String): Long {
        var h = 0L
        for (c in id) h = h * 31 + c.code
        return avatarPalette[(h and 0x7FFFFFFF).toInt() % avatarPalette.size]
    }

    private val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val vibratorManager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
        vibratorManager?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    // Navigation
    private val _currentScreen = MutableStateFlow(AppScreen.MAIN)
    val currentScreen = _currentScreen.asStateFlow()

    // User Profile
    private val _userName = MutableStateFlow(VoxlinkStore.userName(context)).also {
        if (!VoxlinkStore.userNameExists(context)) {
            VoxlinkStore.setUserName(context, it.value)
        }
    }
    val userName: StateFlow<String> = _userName.asStateFlow()

    // Settings
    private val _settings = MutableStateFlow(
        AudioSettings(
            voiceMode = VoxlinkStore.voiceMode(context),
            audioQuality = VoxlinkStore.audioQuality(context),
            outputRoute = VoxlinkStore.outputRoute(context),
            inputGain = VoxlinkStore.inputGain(context).coerceIn(0.5f, 2.0f),
            noiseGateThreshold = VoxlinkStore.noiseGate(context).coerceIn(0.05f, 0.60f),
            voiceProcessingEnabled = VoxlinkStore.voiceProcessingEnabled(context)
        )
    )
    val settings = _settings.asStateFlow()
    val routes=com.example.core.VoiceRoutes(context)

    // Room and Connection
    private val _currentRoom = MutableStateFlow<VoiceRoom?>(null)
    val currentRoom = _currentRoom.asStateFlow()

    private val _connectionState = MutableStateFlow(RoomConnectionState.DISCONNECTED)
    val connectionState = _connectionState.asStateFlow()

    private val bans = mutableSetOf<String>()
    private val isHost = MutableStateFlow(false)

    // Participants merged from native room state + speaking map
    private val _participants = MutableStateFlow<List<Participant>>(emptyList())
    val participants: StateFlow<List<Participant>> = _participants.asStateFlow()

    // Discovered rooms (from LAN beacons)
    private val _discoveredRooms = MutableStateFlow<List<VoiceRoom>>(emptyList())
    val discoveredRooms: StateFlow<List<VoiceRoom>> = _discoveredRooms.asStateFlow()

    private val _networkStatus = MutableStateFlow(
        NetworkStatus(networkName = "Checking local network…")
    )
    val networkStatus: StateFlow<NetworkStatus> = _networkStatus.asStateFlow()

    private val _currentPingMs = MutableStateFlow(0L)
    val currentPingMs: StateFlow<Long> = _currentPingMs.asStateFlow()

    // Mic & Controls
    private val _isPttPressed = MutableStateFlow(false)
    val isPttPressed = _isPttPressed.asStateFlow()

    private val _isContinuousMicActive = MutableStateFlow(false)
    val isContinuousMicActive = _isContinuousMicActive.asStateFlow()

    private val _isMuted = MutableStateFlow(false)
    val isMuted = _isMuted.asStateFlow()

    private val _isDeafened = MutableStateFlow(false)
    val isDeafened = _isDeafened.asStateFlow()

    // Local mic level polled from native (UI polls via a ticker)
    private val _localAudioLevel = MutableStateFlow(0f)
    val localAudioLevel: StateFlow<Float> = _localAudioLevel.asStateFlow()

    private val _masterAudioLevel = MutableStateFlow(0f)
    val masterAudioLevel: StateFlow<Float> = _masterAudioLevel.asStateFlow()

    private val speakingMapInternal = MutableStateFlow<Map<String, Pair<Boolean, Float>>>(emptyMap())

    val micState = combine(
        _currentRoom, _isMuted, _isPttPressed, _isContinuousMicActive, speakingMapInternal,
        VoxlinkNative.hostMuted
    ) { values ->            val room = values[0] as VoiceRoom?
            val muted = values[1] as Boolean
            val ptt = values[2] as Boolean
            val continuous = values[3] as Boolean
            val speaking = values[4] as Map<*, *>
            val hostMuted = values[5] as Boolean
        if (room == null) return@combine MicState.DISABLED
        if (muted || hostMuted) return@combine MicState.DISABLED
        val localSpeaking = (speaking[userId] as? Pair<*, *>)?.first == true
        when (_settings.value.voiceMode) {
            VoiceMode.PUSH_TO_TALK -> if (ptt) MicState.TRANSMITTING else MicState.READY
            VoiceMode.CONTINUOUS -> if (continuous) MicState.TRANSMITTING else MicState.READY
            // VAD transmits on voice; PTT-press forces the gate open too.
            VoiceMode.VOICE_ACTIVATED -> if (localSpeaking || ptt) MicState.TRANSMITTING else MicState.READY
        }
    }

    // Active Speaker text banner
    val activeSpeakerText = _participants.map { list ->
        val speaking = list.filter { it.isSpeaking && !it.isLocalUser }
        when {
            speaking.isEmpty() -> null
            speaking.size == 1 -> "${speaking.first().name} is speaking"
            speaking.size == 2 -> "${speaking[0].name} & ${speaking[1].name} are speaking"
            else -> "${speaking.first().name} + ${speaking.size - 1} others speaking"
        }
    }

    // UI Feedback
    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage = _snackbarMessage.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning = _isScanning.asStateFlow()

    private val _discoveryError = MutableStateFlow<String?>(null)
    val discoveryError = _discoveryError.asStateFlow()

    private val _showExitRoomConfirmation = MutableStateFlow(false)
    val showExitRoomConfirmation = _showExitRoomConfirmation.asStateFlow()

    private var uiTickerJob: Job? = null
    private var joinJob: Job? = null
    private val control = RoomControl(viewModelScope, ::receiveControl)
    private var moving = false
    val loss = MutableStateFlow(0L)

    private fun command(op:String, target:String = "") = JSONObject()
        .put("op",op).put("sender",userId).put("target",target)

    private fun receiveControl(ip:String, msg:JSONObject):Boolean {
        val room = _currentRoom.value ?: return false
        val who = msg.getString("sender")
        val target = msg.getString("target")
        val op = msg.getString("op")
        val members = _participants.value
        if (isHost.value) {
            if (moving || VoxlinkNative.peerIp(who) != ip || members.none { it.id==who && it.admin }) return false
            if (members.none { it.id==target && !it.admin && !it.isHost }) return false
            when(op) {
                "mute","unmute" -> hostMuteUser(target,op=="mute")
                "kick" -> hostKickUser(target)
                else -> return false
            }
            return true
        }
        if (ip != room.hostIp || members.none { it.id==who && it.isHost }) return false
        when(op) {
            "end","kick","ban" -> {
                if (target != userId) return false
                _snackbarMessage.value = when(op) {
                    "end" -> "Room ended"
                    "kick" -> "Removed from room"
                    else -> "Banned from room"
                }
                leaveSession(false)
            }
            "take","move" -> {
                if (members.none { it.id==target && !it.isHost }) return false
                val nextIp = msg.getString("ip")
                val number = msg.getInt("number")
                if (!isValidIpv4(nextIp) || number !in 1000..9999) return false
                val next = room.copy(roomId="VL-$number",hostIp=nextIp,
                    hostName=msg.getString("name"),roomName=msg.getString("room"))
                if (op=="move") {
                    if (target==userId) return false
                    switchHost(next)
                } else {
                    if (target!=userId) return false
                    val blocked = msg.getString("blocked").split(',').filter { it.isNotEmpty() }
                    val roles = msg.getString("admins").split(',').filter { it.isNotEmpty() }
                    val silent = msg.getString("silent").split(',').filter { it.isNotEmpty() }
                    resetForMove()
                    bans.clear()
                    bans.addAll(blocked)
                    VoxlinkNative.setBanList(blocked)
                    VoxlinkNative.setAnnounceInfo(number.toLong(),next.roomName,next.maxParticipants)
                    if (!VoxlinkNative.start(true,nextIp,next.port,userId,_userName.value)) {
                        switchHost(room)
                        return false
                    }
                    isHost.value=true
                    _currentRoom.value=next
                    _connectionState.value=RoomConnectionState.CONNECTED
                    applyAudioPipelineOnStart(next.quality)
                    applyVoiceMode(_settings.value.voiceMode)
                    roles.forEach { VoxlinkNative.grant(it,true) }
                    silent.forEach { VoxlinkNative.muteUser(it,true) }
                    rebuildParticipants(VoxlinkNative.roomMembers.value)
                    _snackbarMessage.value="You now own this room"
                }
            }
            else -> return false
        }
        return true
    }

    private fun resetForMove() {
        VoxlinkNative.stop()
        _isPttPressed.value=false
        _isContinuousMicActive.value=false
        _isDeafened.value=false
        _isMuted.value=false
        _participants.value=emptyList()
        _showExitRoomConfirmation.value=false
    }

    private fun switchHost(next:VoiceRoom) {
        resetForMove()
        _currentRoom.value=null
        _currentScreen.value=AppScreen.JOIN_ROOM
        joinRoom(next)
    }

    fun transfer(id:String) {
        val room = _currentRoom.value ?: return
        if (!isHost.value || moving) return
        val peers = _participants.value.filterNot { it.isHost }
        val next = peers.firstOrNull { it.id==id } ?: return
        val ip = VoxlinkNative.peerIp(id)
        if (ip.isBlank()) return
        val others = peers.filterNot { it.id==id }.map { VoxlinkNative.peerIp(it.id) }
        fun move(op:String) = command(op,id).put("ip",ip).put("name",next.name)
            .put("number",room.roomId.removePrefix("VL-").toInt()).put("room",room.roomName)
        val take = move("take").put("blocked",bans.joinToString(","))
            .put("admins",peers.filter { it.admin && it.id!=id }.joinToString(","){it.id})
            .put("silent",peers.filter { it.isMuted && it.id!=id }.joinToString(","){it.id})
        moving=true
        viewModelScope.launch {
            try {
                if (!control.send(ip,take)) {
                    _snackbarMessage.value="Transfer was not confirmed"
                    return@launch
                }
                if (_currentRoom.value != room) return@launch
                val results=others.map { async { it.isNotBlank() && control.send(it,move("move")) } }.awaitAll()
                if (_currentRoom.value==room) switchHost(room.copy(hostIp=ip,hostName=next.name))
                if (results.contains(false)) _snackbarMessage.value="Some members need to rejoin"
            } finally { moving=false }
        }
    }

    private fun moderate(op:String, id:String) {
        val room = _currentRoom.value ?: return
        viewModelScope.launch {
            if (!control.send(room.hostIp,command(op,id))) _snackbarMessage.value="Action not confirmed"
        }
    }

    private fun notifyPeer(id:String,op:String) {
        val ip = VoxlinkNative.peerIp(id)
        if (ip.isNotBlank()) viewModelScope.launch { control.send(ip,command(op,id)) }
    }

    init {
        VoxDiscoveryAppContext.appContext = context
        VoxlinkNative // trigger library load

        // Check LAN changes even before the user opens discovery. This makes
        // the initial status accurate and restarts automatic scan after Wi-Fi returns.
        viewModelScope.launch(Dispatchers.IO) {
            while (isActive) {
                refreshNetworkStatus()
                delay(if (_isScanning.value || VoxlinkNative.isRunning()) 1500L else 5000L)
            }
        }

        // Wire native events -> UI state
        viewModelScope.launch {
            VoxlinkNative.roomMembers.collect { members -> rebuildParticipants(members) }
        }
        viewModelScope.launch {
            VoxlinkNative.speakingMap.collect { speaking ->
                speakingMapInternal.value = speaking
                rebuildParticipants(VoxlinkNative.roomMembers.value, speaking)
            }
        }
        viewModelScope.launch {
            VoxlinkNative.pingMs.collect { rtt ->
                if (rtt >= 0) _currentPingMs.value = rtt
            }
        }
        viewModelScope.launch {
            VoxlinkNative.kickedEvent.collect { banned ->
                if (banned != null) {
                    VoxlinkNative.clearKickedEvent()
                    _snackbarMessage.value = if (banned) "You were banned by the host"
                                            else "You were removed from the room"
                    leaveSession(notifyHost = false)
                }
            }
        }
        viewModelScope.launch {
            VoxlinkNative.hostLostEvent.collect {
                if (it == 0L || _currentRoom.value == null || isHost.value) return@collect
                val old = _currentRoom.value ?: return@collect
                if (it > 0 && old.roomId != "VL-DIRECT") {
                    _snackbarMessage.value="Reconnecting to room…"
                    switchHost(old)
                    return@collect
                }
                _snackbarMessage.value = "Room closed or host disconnected"
                leaveSession(notifyHost = false)
            }
        }
        viewModelScope.launch {
            VoxlinkNative.hostMuted.collect { hostMutedNow ->
                if (hostMutedNow) {
                    _isPttPressed.value = false
                    _isContinuousMicActive.value = false
                    _snackbarMessage.value = "Muted by host"
                }
                val keepPttOpen = !hostMutedNow && _isPttPressed.value
                val keepContinuousOpen = !hostMutedNow && _isContinuousMicActive.value
                VoxlinkNative.setTransmitEnabled(keepPttOpen || keepContinuousOpen)
            }
        }

        // UI polling ticker: audio levels, room discovery expiry, ping fallback.
        // Interval adapts to what the UI is actually showing — a flat 100ms
        // tick for the whole app lifetime needlessly wakes the CPU on the
        // main and join screens where nothing moves.
        uiTickerJob = viewModelScope.launch {
            while (isActive) {
                val inRoom = VoxlinkNative.isRunning()
                if (inRoom) {
                    VoxlinkNative.recoverStreams()
                    loss.value=VoxlinkNative.packetsLost()
                    val f=VoxlinkNative.frameStats()
                    routes.frames.value="TX ${f[0]}  ·  RX ${f[1]}  ·  Decoded ${f[2]}"
                }
                val scanning = _isScanning.value
                if (!inRoom && !scanning) {
                    // Nothing else to poll; check again in a slow breath.
                    delay(1000)
                    continue
                }
                // VAD self-indication needs a fine-grained level feed; plain
                // meters are fine at 250ms. Room scans just expire beacons.
                val vadActive = _settings.value.voiceMode == VoiceMode.VOICE_ACTIVATED
                delay(if (inRoom && vadActive) 100L else 250L)

                if (inRoom) {
                    val lvl = VoxlinkNative.inputLevel()
                    _localAudioLevel.value = lvl
                    _masterAudioLevel.value = VoxlinkNative.outputLevel()
                    if (_currentPingMs.value <= 0 && VoxlinkNative.lastRttMs() > 0) {
                        _currentPingMs.value = VoxlinkNative.lastRttMs()
                    }
                    // VAD self-indication: the hub doesn't echo your own
                    // SPEAKING_STATE back, so derive local "speaking" from the
                    // live mic level vs the noise gate.
                    if (vadActive) {
                        val cur = speakingMapInternal.value.toMutableMap()
                        val was = cur[userId]?.first == true
                        val now = lvl >= _settings.value.noiseGateThreshold
                        if (now != was) {
                            cur[userId] = now to lvl
                            speakingMapInternal.value = cur
                        }
                    }
                }
                if (scanning) {
                    val rooms = VoxlinkDiscovery.snapshot()
                    _discoveredRooms.value = rooms.map { it.toVoiceRoom() }
                    if (!VoxlinkDiscovery.isListening() && _discoveryError.value == null) {
                        _isScanning.value = false
                        _discoveryError.value = "Room search stopped unexpectedly. Tap Retry to search again."
                    }
                }
            }
        }
    }

    private suspend fun refreshNetworkStatus() {
        val ip = VoxlinkDiscovery.refreshLocalIp()
        val connected = ip != "127.0.0.1"
        withContext(Dispatchers.Main) {
            _networkStatus.value = _networkStatus.value.copy(
                localIp = ip,
                isConnected = connected,
                networkName = when {
                    _currentScreen.value == AppScreen.JOIN_ROOM && !connected -> "Connect to Wi-Fi to find rooms"
                    _currentScreen.value == AppScreen.CREATE_ROOM && !connected -> "Connect to Wi-Fi to host a room"
                    else -> "Local network"
                }
            )
            if (_currentScreen.value == AppScreen.JOIN_ROOM && connected && !_isScanning.value &&
                VoxlinkNative.joinResult.value == null) {
                startRoomDiscovery()
            }
        }
    }

    private fun NativeDiscoveryRoom.toVoiceRoom() = VoiceRoom(
        roomId = roomIdString(),
        roomName = roomName,
        hostName = hostName,
        hostIp = hostIp,
        port = audioPort,
        participantCount = participantCount,
        maxParticipants = maxParticipants,
        quality = AudioQuality.HIGH_QUALITY_48K,
        roomFull = roomFull
    )

    private fun NativeDiscoveryRoom.roomIdString(): String = "VL-$roomId"

    private fun rebuildParticipants(
        members: List<NativeMember>,
        speaking: Map<String, Pair<Boolean, Float>> = speakingMapInternal.value
    ) {
        val room = _currentRoom.value
        val list = members.map { m ->
            val sp = speaking[m.userId]
            Participant(
                id = m.userId,
                name = m.name,
                ipAddress = if (m.isHost) room?.hostIp ?: "" else "",
                isHost = m.isHost,
                admin = m.admin,
                isLocalUser = m.userId == userId,
                isSpeaking = sp?.first ?: false,
                isMuted = m.isMuted,
                isOnline = true,
                audioLevel = sp?.second ?: 0f,
                latencyMs = _currentPingMs.value,
                avatarColorHex = colorFor(m.userId)
            )
        }
        // Ensure the local user is present even before the first ROOM_STATE
        val hasSelf = list.any { it.isLocalUser }
        val final = if (!hasSelf && room != null) {
            list + Participant(
                id = userId,
                name = _userName.value,
                ipAddress = VoxlinkDiscovery.localIp(),
                isHost = isHost.value,
                isLocalUser = true,
                isSpeaking = speaking[userId]?.first == true,
                audioLevel = speaking[userId]?.second ?: 0f,
                avatarColorHex = colorFor(userId)
            )
        } else list
        _participants.value = final
    }

    fun setUserName(name: String) {
        val cleaned = name.trim().take(32)
        if (cleaned.isNotBlank()) {
            _userName.value = cleaned
            VoxlinkStore.setUserName(context, cleaned)
            rebuildParticipants(VoxlinkNative.roomMembers.value)
        }
    }

    fun navigateTo(screen: AppScreen) {
        if (screen==AppScreen.MAIN && joinJob?.isActive==true) leaveSession(true)
        when (screen) {
            AppScreen.JOIN_ROOM -> startRoomDiscovery()
            AppScreen.CREATE_ROOM -> {
                stopRoomDiscovery()
                val ip = VoxlinkDiscovery.refreshLocalIp()
                val networkAvailable = ip != "127.0.0.1"
                _networkStatus.value = _networkStatus.value.copy(
                    localIp = ip,
                    isConnected = networkAvailable,
                    networkName = if (networkAvailable) "Local network" else "Connect to Wi-Fi to host a room"
                )
            }
            else -> stopRoomDiscovery()
        }
        _currentScreen.value = screen
    }

    // ==========================================
    // ROOM ACTIONS
    // ==========================================

    fun createRoom(roomName: String, quality: AudioQuality) {
        if (VoxlinkNative.isRunning() || _connectionState.value == RoomConnectionState.CONNECTING) {
            _snackbarMessage.value = "A voice session is already active"
            return
        }
        val localIp = VoxlinkDiscovery.refreshLocalIp()
        if (localIp == "127.0.0.1") {
            _networkStatus.value = _networkStatus.value.copy(localIp = localIp, isConnected = false)
            _snackbarMessage.value = "Connect to Wi-Fi or Ethernet before creating a room"
            return
        }
        _networkStatus.value = _networkStatus.value.copy(localIp = localIp, isConnected = true)
        val roomNum = SecureRandom().nextInt(9000) + 1000
        val roomId = "VL-$roomNum"

        if (quality != _settings.value.audioQuality) updateSettings(_settings.value.copy(audioQuality=quality))
        val room = VoiceRoom(
            roomId = roomId,
            roomName = roomName.trim().ifBlank { "Alpha Channel" }.take(32),
            hostName = _userName.value,
            hostIp = localIp,
            port = 42889,
            quality = quality,
            createdAt = System.currentTimeMillis()
        )

        _connectionState.value = RoomConnectionState.CONNECTING
        bans.clear()
        isHost.value = true

        // Host identity: same persistent device id
        val nativeRoomId = roomNum.toLong()
        VoxlinkNative.setAnnounceInfo(nativeRoomId, room.roomName, room.maxParticipants)
        VoxlinkNative.setBanList(bans.toSet().toList())
        VoxlinkNative.setNoiseGate(_settings.value.noiseGateThreshold)
        VoxlinkNative.setInputGain(_settings.value.inputGain)
        applyVoiceMode(_settings.value.voiceMode)
        VoxlinkNative.setQualityProfile(if (quality == AudioQuality.LOW_LATENCY_16K) 0 else 1)

        val ok = VoxlinkNative.start(
            host = true,
            hostIp = localIp,
            audioPort = room.port,
            userId = userId,
            userName = _userName.value
        )

        if (ok) {
            _currentRoom.value = room
            _connectionState.value = RoomConnectionState.CONNECTED
            _currentScreen.value = AppScreen.VOICE_ROOM
            control.listen()
            VoxlinkService.start(context, room.roomName)
            applyAudioPipelineOnStart(quality)
            rebuildParticipants(emptyList())
            vibrate(50)
            _snackbarMessage.value = "Room Created: ${room.roomName} ($roomId)"
        } else {
            isHost.value = false
            _connectionState.value = RoomConnectionState.ERROR
            _snackbarMessage.value = "Failed to start room. Check mic permission / Wi-Fi."
        }
    }

    fun joinRoom(room: VoiceRoom) {
        if (joinJob?.isActive == true || VoxlinkNative.isRunning()) {
            _snackbarMessage.value = "A room connection is already active"
            return
        }
        _connectionState.value = RoomConnectionState.CONNECTING
        isHost.value = false

        VoxlinkNative.setNoiseGate(_settings.value.noiseGateThreshold)
        VoxlinkNative.setInputGain(_settings.value.inputGain)
        applyVoiceMode(_settings.value.voiceMode)
        VoxlinkNative.setQualityProfile(
            if (room.quality == AudioQuality.LOW_LATENCY_16K) 0 else 1)

        val hostIp = room.hostIp
        val port = if (room.port in 1024..65535) room.port else 42889
        val nativeRoomId = room.roomId.filter { it.isDigit() }.toLongOrNull() ?: 0L

        val ok = VoxlinkNative.start(
            host = false,
            hostIp = hostIp,
            audioPort = port,
            userId = userId,
            userName = _userName.value
        )
        if (!ok) {
            _connectionState.value = RoomConnectionState.ERROR
            _snackbarMessage.value = "Connection failed to $hostIp:$port"
            return
        }

        // Native sendJoinRequest retransmits internally (12x @400ms); give the
        // handshake up to 8s before declaring the host unreachable.
        VoxlinkNative.clearJoinResult()
        VoxlinkNative.sendJoinRequest(nativeRoomId)

        // Wait for JOIN_ACCEPT / JOIN_REJECT (native listener) with timeout
        joinJob = viewModelScope.launch {
            val deadline = System.currentTimeMillis() + 8000
            var accepted: Pair<Boolean, RejectCode>? = null
            while (System.currentTimeMillis() < deadline) {
                accepted = VoxlinkNative.joinResult.value
                if (accepted != null) break
                delay(50)
            }
            VoxlinkNative.clearJoinResult()
            if (accepted?.first == true) {
                _currentRoom.value = room
                _connectionState.value = RoomConnectionState.CONNECTED
                _currentScreen.value = AppScreen.VOICE_ROOM
                stopRoomDiscovery()
                control.listen()
                VoxlinkService.start(context, room.roomName)
                applyAudioPipelineOnStart(_settings.value.audioQuality)
                vibrate(50)
                _snackbarMessage.value = "Connected to ${room.roomName}"
                joinJob = null
            } else {
                VoxlinkNative.stop()
                control.close()
                routes.stop()
                VoxlinkService.stop(context)
                _connectionState.value = RoomConnectionState.ERROR
                val why = when (accepted?.second) {
                    RejectCode.ROOM_FULL -> "Room is full"
                    RejectCode.BANNED -> "You are banned on this host"
                    RejectCode.KICKED -> "You were removed"
                    RejectCode.VERSION_MISMATCH -> "Version mismatch"
                    null -> "No response from host"
                    else -> "Check your ID and room"
                }
                _snackbarMessage.value = "Join failed: $why"
                joinJob = null
            }
        }
    }

    fun joinDirectIp(ip: String, port: Int, roomName: String) {
        val cleanedIp = ip.trim()
        if (!isValidIpv4(cleanedIp) || port !in 1024..65535) {
            _snackbarMessage.value = "Enter a valid IPv4 address and port (1024–65535)"
            return
        }
        val room = VoiceRoom(
            roomId = "VL-DIRECT",
            roomName = roomName.trim().ifBlank { "Direct Room" }.take(32),
            hostName = "Remote Host",
            hostIp = cleanedIp,
            port = port
        )
        joinRoom(room)
    }

    fun requestExitRoomConfirmation() {
        _showExitRoomConfirmation.value = true
    }

    fun dismissExitRoomConfirmation() {
        _showExitRoomConfirmation.value = false
    }

    fun exitRoom() {
        _showExitRoomConfirmation.value = false
        if (moving) return
        if (isHost.value) _participants.value.filterNot { it.isHost }.forEach { notifyPeer(it.id,"end") }
        leaveSession(notifyHost = true)
    }

    private fun leaveSession(notifyHost: Boolean) {
        control.close()
        routes.stop()
        joinJob?.cancel()
        joinJob = null
        if (VoxlinkNative.isRunning()) {
            if (notifyHost) VoxlinkNative.sendLeave()
            VoxlinkNative.stop()
        }
        VoxlinkService.stop(context)
        _connectionState.value = RoomConnectionState.DISCONNECTED
        _currentRoom.value = null
        _showExitRoomConfirmation.value = false
        _connectionState.value = RoomConnectionState.DISCONNECTED
        _isPttPressed.value = false
        _isContinuousMicActive.value = false
        _isMuted.value = false
        _isDeafened.value = false
        _localAudioLevel.value = 0f
        _masterAudioLevel.value = 0f
        _participants.value = emptyList()
        _currentPingMs.value = 0L
        _currentScreen.value = AppScreen.MAIN
        vibrate(30)
    }

    // ==========================================
    // DISCOVERY
    // ==========================================

    fun startRoomDiscovery() {
        val ip = VoxlinkDiscovery.refreshLocalIp()
        val networkAvailable = ip != "127.0.0.1"
        _networkStatus.value = _networkStatus.value.copy(
            localIp = ip,
            isConnected = networkAvailable,
            networkName = if (networkAvailable) "Local network" else "Connect to Wi-Fi to find rooms"
        )
        _discoveredRooms.value = emptyList()
        _discoveryError.value = null
        if (!networkAvailable) {
            _isScanning.value = false
            VoxlinkDiscovery.stop()
            _discoveryError.value = "Connect to the same Wi-Fi network as the host, then tap Retry."
            return
        }


        _isScanning.value = true
        VoxlinkDiscovery.start(
            scope = viewModelScope,
            onRoomsChanged = {
                _discoveredRooms.value = VoxlinkDiscovery.snapshot().map { it.toVoiceRoom() }
            },
            onError = {
                _isScanning.value = false
                _discoveryError.value = "Room search stopped. Check your Wi-Fi and tap Retry."
            }
        )
    }

    fun stopRoomDiscovery() {
        _isScanning.value = false
        VoxlinkDiscovery.stop()
    }

    // ==========================================
    // VOICE CONTROLS & PTT
    // ==========================================

    fun onPttPressed() {
        if (_isMuted.value || VoxlinkNative.hostMuted.value) return
        _isPttPressed.value = true
        VoxlinkNative.setTransmitEnabled(true)
        vibrate(40)
    }

    fun onPttReleased() {
        _isPttPressed.value = false
        VoxlinkNative.setTransmitEnabled(
            _settings.value.voiceMode == VoiceMode.CONTINUOUS && _isContinuousMicActive.value
        )
        vibrate(20)
    }

    fun toggleContinuousMic() {
        if (_isMuted.value || VoxlinkNative.hostMuted.value) return
        val next = !_isContinuousMicActive.value
        _isContinuousMicActive.value = next
        VoxlinkNative.setTransmitEnabled(next)
        vibrate(next)
    }

    fun toggleMute() {
        val next = !_isMuted.value
        _isMuted.value = next
        VoxlinkNative.setMuted(next)
        if (next) {
            VoxlinkNative.setTransmitEnabled(false)
            _isContinuousMicActive.value = false
            _isPttPressed.value = false
        } else {
            val keepContinuousOpen = _settings.value.voiceMode == VoiceMode.CONTINUOUS &&
                _isContinuousMicActive.value
            VoxlinkNative.setTransmitEnabled(keepContinuousOpen || _isPttPressed.value)
        }
        vibrate(next)
        _snackbarMessage.value = if (next) "Microphone Muted" else "Microphone Unmuted"
    }

    fun toggleDeafen() {
        val next = !_isDeafened.value
        _isDeafened.value = next
        VoxlinkNative.setDeafened(next)
        vibrate(next)
        _snackbarMessage.value = if (next) "Deafened (All audio output muted)" else "Undeafened"
    }

    fun toggleSpeakerRoute() {
        val current = _settings.value.outputRoute
        val next = if (current == AudioOutputRoute.EARPIECE) {
            AudioOutputRoute.SPEAKERPHONE
        } else {
            AudioOutputRoute.EARPIECE
        }
        updateSettings(_settings.value.copy(outputRoute = next))
        _snackbarMessage.value = "Audio routed to ${next.label}"
    }

    /** Push the user's saved route/voice-processing/quality prefs into the fresh engine. */
    private fun applyAudioPipelineOnStart(quality: AudioQuality = _settings.value.audioQuality) {
        val s = _settings.value
        routes.start()
        if (!s.voiceProcessingEnabled) {
            VoxlinkNative.setInputProcessing(false, false)
        }
        VoxlinkNative.setQualityProfile(if (quality == AudioQuality.LOW_LATENCY_16K) 0 else 1)
    }

    private fun applyVoiceMode(mode: VoiceMode) {
        VoxlinkNative.setVoiceActivated(mode == VoiceMode.VOICE_ACTIVATED)
    }

    private fun isValidIpv4(value: String): Boolean {
        val octets = value.split('.')
        return octets.size == 4 && octets.all { part ->
            val octet = part.toIntOrNull()
            part.isNotEmpty() && part.all(Char::isDigit) && octet != null && octet in 0..255
        }
    }

    fun updateSettings(newSettings: AudioSettings) {
        val normalized = newSettings.copy(
            inputGain = newSettings.inputGain.coerceIn(0.5f, 2.0f),
            noiseGateThreshold = newSettings.noiseGateThreshold.coerceIn(0.05f, 0.60f)
        )
        val prev = _settings.value
        _settings.value = normalized
        VoxlinkStore.setVoiceMode(context, normalized.voiceMode)
        VoxlinkStore.setAudioQuality(context, normalized.audioQuality)
        VoxlinkStore.setOutputRoute(context, normalized.outputRoute)
        VoxlinkStore.setInputGain(context, normalized.inputGain)
        VoxlinkStore.setNoiseGate(context, normalized.noiseGateThreshold)
        VoxlinkStore.setVoiceProcessingEnabled(context, normalized.voiceProcessingEnabled)
        VoxlinkNative.setNoiseGate(normalized.noiseGateThreshold)
        VoxlinkNative.setInputGain(normalized.inputGain)
        applyVoiceMode(normalized.voiceMode)
        val micGate = when (normalized.voiceMode) {
            VoiceMode.PUSH_TO_TALK -> _isPttPressed.value
            VoiceMode.CONTINUOUS -> _isContinuousMicActive.value || _isPttPressed.value
            VoiceMode.VOICE_ACTIVATED -> _isPttPressed.value
        }
        VoxlinkNative.setTransmitEnabled(micGate)
        if (VoxlinkNative.isRunning()) {
            // Quality is a live encoder ctl — cheap, always safe to apply.
            VoxlinkNative.setQualityProfile(
                if (normalized.audioQuality == AudioQuality.LOW_LATENCY_16K) 0 else 1)
        }
        // Apply routing / processing changes only when the user actually
        // flipped them (each native call re-opens a stream).
        if (VoxlinkNative.isRunning()) {
            if (normalized.outputRoute != prev.outputRoute) {
                routes.start()
            }
            if (normalized.voiceProcessingEnabled != prev.voiceProcessingEnabled) {
                VoxlinkNative.setInputProcessing(
                    normalized.voiceProcessingEnabled,
                    normalized.voiceProcessingEnabled
                )
            }
        }
    }

    // ==========================================
    // HOST ADMIN (exposed for room screen: mute/kick/ban/unban)
    // ==========================================

    fun hostMuteUser(memberId: String, muted: Boolean) {
        if (!isHost.value) return moderate(if(muted) "mute" else "unmute",memberId)
        VoxlinkNative.muteUser(memberId, muted)
    }

    fun hostKickUser(memberId: String) {
        if (!isHost.value) return moderate("kick",memberId)
        notifyPeer(memberId,"kick")
        VoxlinkNative.kickUser(memberId)
    }

    fun hostBanUser(memberId: String) {
        if (!isHost.value) return
        notifyPeer(memberId,"ban")
        VoxlinkNative.banUser(memberId)
        bans.add(memberId)
        _snackbarMessage.value = "Banned from this room"
    }

    fun currentBanList(): Set<String> = bans.toSet()

    fun unbanUser(memberId: String) {
        bans.remove(memberId)
        VoxlinkNative.setBanList(bans.toSet().toList())
        _snackbarMessage.value = "User unbanned"
    }

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    private fun vibrate(durationOrState: Any) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val ms = when (durationOrState) {
                    is Number -> durationOrState.toLong()
                    is Boolean -> if (durationOrState) 40L else 20L
                    else -> 30L
                }
                vibrator?.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(30)
            }
        } catch (_: Exception) {}
    }

    override fun onCleared() {
        routes.stop()
        control.close()
        VoxlinkService.stop(context)
        super.onCleared()
        VoxlinkDiscovery.stop()
        if (VoxlinkNative.isRunning()) VoxlinkNative.stop()
    }
}


