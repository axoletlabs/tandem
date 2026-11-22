package com.imluckii.watchparty.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MagnetBuilderTest {

    @Test
    fun buildsAnInfoHashMagnetWithEncodedTrackers() {
        val magnet = MagnetBuilder.build(
            "ABCDEF0123456789ABCDEF0123456789ABCDEF01",
            listOf(
                "udp://tracker.example:1337/announce",
                "tracker:https://tracker.example/announce?x=1&y=2",
                "udp://tracker.example:1337/announce",
                "not a tracker",
            ),
        )

        assertTrue(magnet.startsWith("magnet:?xt=urn:btih:abcdef0123456789abcdef0123456789abcdef01"))
        assertEquals(2, Regex("&tr=").findAll(magnet).count())
        assertTrue(magnet.contains("tr=udp%3A%2F%2Ftracker.example%3A1337%2Fannounce"))
        assertTrue(magnet.contains("https%3A%2F%2Ftracker.example%2Fannounce%3Fx%3D1%26y%3D2"))
        assertFalse(magnet.contains("not%20a%20tracker"))
    }

    @Test
    fun omitsTheTrackerSectionWhenNoneAreUsable() {
        assertEquals(
            "magnet:?xt=urn:btih:abcdef0123456789abcdef0123456789abcdef01",
            MagnetBuilder.build(
                "abcdef0123456789abcdef0123456789abcdef01",
                listOf("magnet:?xt=urn:btih:other"),
            ),
        )
    }

    @Test
    fun rejectsInvalidHashes() {
        try {
            MagnetBuilder.build("nope", emptyList())
            fail("Expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("hash"))
        }
    }
}
