package com.example

import com.example.core.NativeDiscoveryRoom
import com.example.core.VoxlinkDiscovery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress

class VoxlinkDiscoveryTest {

    @Test
    fun parsesRoomAnnounceAndUsesSenderIp() {
        val packet = announce(roomId = 1234, roomName = "Squad", hostName = "Host")

        val room = VoxlinkDiscovery.parseAnnounceForTest(
            packet,
            InetSocketAddress(InetAddress.getByName("192.168.1.42"), 42888)
        )

        assertEquals(
            NativeDiscoveryRoom(
                roomId = 1234,
                hostIp = "192.168.1.42",
                audioPort = 42889,
                roomName = "Squad",
                hostName = "Host",
                participantCount = 1,
                maxParticipants = 8,
                roomFull = false
            ),
            room
        )
    }

    @Test
    fun rejectsMalformedAnnounceWithoutThrowing() {
        assertNull(VoxlinkDiscovery.parseAnnounceForTest(byteArrayOf(0x56, 0x01), null))

        val packet = announce(roomId = 1234, roomName = "Squad", hostName = "Host")
        packet[2] = 99
        assertNull(
            VoxlinkDiscovery.parseAnnounceForTest(
                packet,
                InetSocketAddress(InetAddress.getLoopbackAddress(), 42888)
            )
        )
    }

    @Test
    fun roomRegistryExpiresAfterBeaconStops() {
        VoxlinkDiscovery.clearRoomsForTest()
        VoxlinkDiscovery.upsertRoomForTest(
            NativeDiscoveryRoom(77, "192.168.1.5", 42889, "Room", "Host", 1, 8, false),
            seenAtMs = System.currentTimeMillis() - 5_000
        )

        assertTrue(VoxlinkDiscovery.snapshot().isEmpty())
        VoxlinkDiscovery.clearRoomsForTest()
    }

    private fun announce(roomId: Int, roomName: String, hostName: String): ByteArray {
        val room = roomName.toByteArray(Charsets.UTF_8)
        val host = hostName.toByteArray(Charsets.UTF_8)
        val packet = ByteArray(24 + room.size + host.size)
        packet[0] = 0x56
        packet[1] = 0x01
        packet[2] = 0x01
        putU32(packet, 4, roomId)
        putU16(packet, 12, 42889)
        putU16(packet, 14, 1)
        putU16(packet, 16, 8)
        packet[18] = 48
        putU16(packet, 20, room.size)
        putU16(packet, 22, host.size)
        room.copyInto(packet, 24)
        host.copyInto(packet, 24 + room.size)
        return packet
    }

    private fun putU16(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = (value and 0xFF).toByte()
        bytes[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun putU32(bytes: ByteArray, offset: Int, value: Int) {
        putU16(bytes, offset, value and 0xFFFF)
        putU16(bytes, offset + 2, value ushr 16)
    }
}
