package com.axolet.tandem.ui

import com.axolet.tandem.sync.RoomCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvKeypadTest {
    @Test
    fun keypadMatchesRoomAlphabetWithNoAmbiguousCharacters() {
        val letters = TV_KEYPAD_ROWS.flatten().filterNotNull()
        assertEquals(RoomCode.CODE_CHARS.toList(), letters)
        for (ambiguous in listOf('I', 'L', 'O', '0', '1')) {
            assertFalse("Ambiguous character $ambiguous should not appear", ambiguous in letters)
        }
        assertEquals(1, TV_KEYPAD_ROWS.flatten().count { it == null })
    }

    @Test
    fun appendNormalisesAndCapsAtSixCharacters() {
        var code = ""
        for (ch in listOf('a', 'b', '2', 'k', 'm', '9', 'x')) {
            code = TvCode.append(code, ch)
        }
        assertEquals("AB2KM9", code)
        assertTrue(TvCode.isComplete(code))
    }

    @Test
    fun appendIgnoresInvalidAndAmbiguousCharacters() {
        assertEquals("A", TvCode.append("A", '0'))
        assertEquals("A", TvCode.append("A", 'O'))
        assertEquals("A", TvCode.append("A", '1'))
        assertEquals("A", TvCode.append("A", 'I'))
        assertEquals("A", TvCode.append("A", 'L'))
        assertEquals("A", TvCode.append("A", '-'))
    }

    @Test
    fun deleteDropsLastCharacterAndHandlesEmpty() {
        assertEquals("AB2", TvCode.delete("AB2K"))
        assertEquals("", TvCode.delete(""))
        assertFalse(TvCode.isComplete("AB2KM"))
    }

    @Test
    fun onlyExtractsCodeFromInviteLinkOrRawText() {
        assertEquals("AB2KM9", TvCode.only("https://tandem.axolet.com/j/ab2km9"))
        assertEquals("AB2KM9", TvCode.only("  ab-2k m9! "))
    }
}
