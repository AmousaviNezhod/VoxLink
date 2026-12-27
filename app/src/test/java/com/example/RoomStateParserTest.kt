package com.example

import com.example.core.RejectCode
import com.example.core.RoomStateParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for the room-state wire parser (Kotlin side of the native
 * ROOM_STATE marshalling) and the join-reject reason mapping.
 */
class RoomStateParserTest {

    @Test
    fun parsesFullMemberLine() {
        val m = RoomStateParser.parseMemberLine("abc123\u001FAmir\u001F1\u001F0")!!
        assertEquals("abc123", m.userId)
        assertEquals("Amir", m.name)
        assertTrue(m.isHost)
        assertFalse(m.isMuted)
    }

    @Test
    fun parsesMutedNonHostMember() {
        val m = RoomStateParser.parseMemberLine("def456\u001FSara\u001F0\u001F1")!!
        assertFalse(m.isHost)
        assertTrue(m.isMuted)
    }

    @Test
    fun skipsMalformedLines() {
        assertNull(RoomStateParser.parseMemberLine(""))
        assertNull(RoomStateParser.parseMemberLine("only-one"))
        assertNull(RoomStateParser.parseMemberLine("a\u001Fb\u001Fc"))
    }

    @Test
    fun namesMayContainUnitSeparatorPadding() {
        // 5 fields: extra separators tolerated, name stays field 2
        val m = RoomStateParser.parseMemberLine("u\u001FN\u001F0\u001F0\u001Fextra")!!
        assertEquals("N", m.name)
    }

    @Test
    fun parseAllFiltersInvalidEntries() {
        val members = RoomStateParser.parseAll(
            arrayOf(
                "h\u001FHost\u001F1\u001F0",
                "garbage",
                "c\u001FClient\u001F0\u001F1"
            )
        )
        assertEquals(2, members.size)
        assertEquals("h", members[0].userId)
        assertEquals("c", members[1].userId)
    }

    @Test
    fun rejectCodeMapping() {
        assertEquals(RejectCode.ROOM_FULL, RejectCode.from(1))
        assertEquals(RejectCode.BANNED, RejectCode.from(2))
        assertEquals(RejectCode.KICKED, RejectCode.from(3))
        assertEquals(RejectCode.VERSION_MISMATCH, RejectCode.from(4))
        // Unknown codes degrade to OTHER, never throw
        assertEquals(RejectCode.OTHER, RejectCode.from(99))
        assertEquals(RejectCode.OTHER, RejectCode.from(-1))
    }
}
