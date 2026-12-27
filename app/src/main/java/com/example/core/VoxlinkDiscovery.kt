package com.example.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketAddress
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Application context holder — discovery runs in a singleton object that
 * outlives any one screen, so services resolve against the app context.
 */
internal object VoxDiscoveryAppContext {
    @Volatile lateinit var appContext: android.content.Context
}

/**
 * LAN discovery listener. The HOST side beacons are emitted by the native
 * engine (HOST_ANNOUNCE on port 42888, ~1/s). This class binds the discovery
 * port, parses those beacons and publishes the room list.
 *
 * Runs fully offline: UDP broadcast on the local subnet, no internet.
 */
object VoxlinkDiscovery {

    private const val DISCOVERY_PORT = 42888
    private const val PACKET_MAGIC = 0x56
    private const val PROTOCOL_VERSION = 1
    private const val TYPE_HOST_ANNOUNCE = 0x01

    private val listenerLock = Any()
    private var listenJob: Job? = null
    private var listenSocket: DatagramSocket? = null

    @Volatile
    private var lastLocalIp: String = "127.0.0.1"

    fun localIp(): String = lastLocalIp

    /** Resolve the active Wi-Fi/Ethernet IPv4 address (no internet required). */
    fun refreshLocalIp(): String {
        try {
            val context = VoxDiscoveryAppContext.appContext
            val connectivity = context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE)
                    as? ConnectivityManager
            val network = connectivity?.activeNetwork
            val capabilities = network?.let(connectivity::getNetworkCapabilities)
            val isLocalTransport = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true ||
                    capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
            if (isLocalTransport) {
                val address = connectivity?.getLinkProperties(network)?.linkAddresses
                    ?.asSequence()
                    ?.mapNotNull { it.address as? java.net.Inet4Address }
                    ?.firstOrNull { !it.isLoopbackAddress }
                    ?.hostAddress
                if (!address.isNullOrBlank()) {
                    lastLocalIp = address
                    return address
                }
            }
        } catch (_: SecurityException) {
            lastLocalIp = "127.0.0.1"
            return lastLocalIp
        } catch (_: Exception) {
            // Fall through to loopback; do not mistake a mobile/VPN IP for LAN.
        }
        // Tethering interfaces and unvalidated Wi-Fi may not be the default network.
        val lan = runCatching {
            java.net.NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback && it.name.lowercase().matches(
                    Regex("(wlan|wifi|ap|swlan|softap|eth|bridge|br|wlan_ap|ap_br)[a-z0-9_-]*")) }
                .sortedByDescending { it.name.startsWith("ap") || it.name.startsWith("swlan") }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<java.net.Inet4Address>()
                .firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }?.hostAddress
        }.getOrNull()
        lastLocalIp = lan ?: "127.0.0.1"
        return lastLocalIp
    }

    fun start(
        scope: CoroutineScope,
        onRoomsChanged: () -> Unit,
        onError: () -> Unit = {}
    ) {
        if (isListening()) return
        stop()
        startFresh(scope, onRoomsChanged, onError)
    }

    private fun startFresh(
        scope: CoroutineScope,
        onRoomsChanged: () -> Unit,
        onError: () -> Unit
    ) {
        synchronized(listenerLock) {
            acquireMulticastLock()
            val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                val coroutineContext = currentCoroutineContext()
                val thisJob = coroutineContext[Job]
                var socket: DatagramSocket? = null
                try {
                    val openedSocket = DatagramSocket(null)
                    synchronized(listenerLock) {
                        if (listenJob !== thisJob || !coroutineContext.isActive) {
                            openedSocket.close()
                            return@launch
                        }
                        socket = openedSocket
                        listenSocket = openedSocket
                    }
                    openedSocket.reuseAddress = true
                    openedSocket.broadcast = true
                    openedSocket.bind(InetSocketAddress(DISCOVERY_PORT))

                    val buf = ByteArray(1024)
                    val packet = DatagramPacket(buf, buf.size)
                    while (isActive) {
                        packet.length = buf.size
                        openedSocket.receive(packet)
                        val room = parseAnnounce(buf, packet.length, packet.socketAddress)
                            ?: continue
                        roomsMutex.withLock { upsertRoom(room) }
                        withContext(Dispatchers.Main) { onRoomsChanged() }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Report a bind/listen failure so the screen can explain that
                    // automatic discovery stopped instead of showing an endless scan.
                    if (coroutineContext.isActive) {
                        withContext(Dispatchers.Main) { onError() }
                    }
                } finally {
                    val finishedCurrentListener = synchronized(listenerLock) {
                        try { socket?.close() } catch (_: Exception) {}
                        if (listenSocket === socket) listenSocket = null
                        if (listenJob === thisJob) {
                            listenJob = null
                            releaseMulticastLock()
                            true
                        } else false
                    }
                    if (finishedCurrentListener) clearRoomRegistry()
                }
            }
            listenJob = job
            job.start()
        }
    }

    fun isListening(): Boolean = synchronized(listenerLock) {
        listenJob?.isActive == true
    }

    fun stop() {
        synchronized(listenerLock) {
            listenJob?.cancel()
            listenJob = null
            try { listenSocket?.close() } catch (_: Exception) {}
            listenSocket = null
            releaseMulticastLock()
        }
        clearRoomRegistry()
    }

    private fun clearRoomRegistry() = roomsMutex.withLock {
        rooms.clear()
        roomTimestamps.clear()
    }

    // ------------------------------------------------------------------
    // MulticastLock: many OEM radios (MIUI/HyperOS battery tuning chief
    // among them) drop UDP broadcast frames while the screen is off or the
    // app is backgrounded unless this lock is held. Without it discovery
    // hears nothing on a large share of devices.
    // ------------------------------------------------------------------

    private var multicastLock: android.net.wifi.WifiManager.MulticastLock? = null

    private fun acquireMulticastLock() {
        if (multicastLock?.isHeld == true) return
        try {
            @Suppress("DEPRECATION")
            val wifi = VoxDiscoveryAppContext.appContext
                .getSystemService(android.content.Context.WIFI_SERVICE)
                    as? android.net.wifi.WifiManager
            wifi?.createMulticastLock("voxlink_discovery")?.let { lock ->
                lock.setReferenceCounted(false)
                lock.acquire()
                multicastLock = lock
            }
        } catch (_: Exception) {}
    }

    private fun releaseMulticastLock() {
        try { multicastLock?.release() } catch (_: Exception) {}
        multicastLock = null
    }

    // ------------------------------------------------------------------
    // Room registry with expiry (beacon lost for 4s => room gone)
    // ------------------------------------------------------------------

    private val roomsMutex = ReentrantLock()
    private val rooms = LinkedHashMap<Long, NativeDiscoveryRoom>()
    private val roomTimestamps = HashMap<Long, Long>()

    fun snapshot(): List<NativeDiscoveryRoom> = roomsMutex.withLock {
        val now = System.currentTimeMillis()
        val expiredIds = rooms.filterValues { room ->
            now - (roomTimestamps[room.roomId] ?: 0L) > 4000
        }.keys
        expiredIds.forEach { id ->
            rooms.remove(id)
            roomTimestamps.remove(id)
        }
        rooms.values.toList()
    }

    private fun upsertRoom(room: NativeDiscoveryRoom) {
        rooms[room.roomId] = room
        roomTimestamps[room.roomId] = System.currentTimeMillis()
    }

    internal fun parseAnnounceForTest(data: ByteArray, from: SocketAddress?): NativeDiscoveryRoom? =
        from?.let { parseAnnounce(data, data.size, it) }

    internal fun upsertRoomForTest(room: NativeDiscoveryRoom, seenAtMs: Long) = roomsMutex.withLock {
        rooms[room.roomId] = room
        roomTimestamps[room.roomId] = seenAtMs
    }

    internal fun clearRoomsForTest() = roomsMutex.withLock {
        rooms.clear()
        roomTimestamps.clear()
    }

    // ------------------------------------------------------------------
    // HOST_ANNOUNCE parsing (must mirror protocol.h AnnounceHeader, LE)
    // ------------------------------------------------------------------

    private fun parseAnnounce(data: ByteArray, len: Int, from: SocketAddress): NativeDiscoveryRoom? {
        if (len < 24) return null
        if (data[0].toInt() and 0xFF != PACKET_MAGIC) return null
        if (data[1].toInt() != TYPE_HOST_ANNOUNCE) return null
        if (data[2].toInt() and 0xFF != PROTOCOL_VERSION) return null

        val hostIp = (from as? java.net.InetSocketAddress)?.address?.hostAddress ?: return null

        fun u16(off: Int) = (data[off].toInt() and 0xFF) or ((data[off + 1].toInt() and 0xFF) shl 8)
        fun u32(off: Int): Long = (u16(off).toLong() and 0xFFFF) or
                ((u16(off + 2).toLong() and 0xFFFF) shl 16)

        val roomId = u32(4)
        // hostId @8, audioPort @12, participants @14, max @16,
        // sampleRateKhz @18, flags @19, roomNameLen @20, hostNameLen @22
        val audioPort = u16(12)
        val participants = u16(14)
        val maxParticipants = u16(16)
        if (audioPort !in 1024..65535 || maxParticipants !in 2..17 || participants > maxParticipants) return null
        val roomFull = (data[19].toInt() and 1) != 0
        val roomNameLen = u16(20)
        val hostNameLen = u16(22)
        var off = 24
        if (len < off + roomNameLen + hostNameLen) return null
        val roomName = String(data, off, roomNameLen, Charsets.UTF_8)
        off += roomNameLen
        val hostName = String(data, off, hostNameLen, Charsets.UTF_8)

        if (roomName.isEmpty()) return null
        return NativeDiscoveryRoom(
            roomId = roomId,
            hostIp = hostIp,
            audioPort = audioPort,
            roomName = roomName,
            hostName = hostName,
            participantCount = participants,
            maxParticipants = maxParticipants,
            roomFull = roomFull
        )
    }
}
