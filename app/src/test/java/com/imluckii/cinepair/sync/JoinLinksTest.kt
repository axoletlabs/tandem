package com.imluckii.cinepair.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

internal class JoinLinksTest {

    @Test
    fun parsesLocalUri() {
        val target = requireNotNull(JoinLinks.parse("cinepair://192.168.1.20:8987/ABC123"))
        assertEquals("192.168.1.20", target.host)
        assertEquals(8987, target.port)
        assertEquals("ABC123", target.code)
    }

    @Test
    fun parsesLocalUriCaseInsensitivelyAndNormalisesCode() {
        val target = requireNotNull(JoinLinks.parse("WP://Living-Room.local:9000/abc123"))
        assertEquals("Living-Room.local", target.host)
        assertEquals(9000, target.port)
        assertEquals("ABC123", target.code)
    }

    @Test
    fun parsesRelayQr() {
        val target = requireNotNull(JoinLinks.parse("cinepair://join/ABC123"))
        assertNull(target.host)
        assertEquals(8987, target.port)
        assertEquals("ABC123", target.code)
    }

    @Test
    fun parsesBareRelayCode() {
        val target = requireNotNull(JoinLinks.parse("  abc123 \n"))
        assertNull(target.host)
        assertEquals("ABC123", target.code)
    }

    @Test
    fun parsesShareTextForm() {
        val target = requireNotNull(JoinLinks.parse("192.168.1.20:8987  ·  ABC123"))
        assertEquals("192.168.1.20", target.host)
        assertEquals(8987, target.port)
        assertEquals("ABC123", target.code)
    }

    @Test
    fun rejectsBadPayloads() {
        assertNull(JoinLinks.parse(null))
        assertNull(JoinLinks.parse(""))
        assertNull(JoinLinks.parse("cinepair://192.168.1.20:0/ABC123"))
        assertNull(JoinLinks.parse("cinepair://192.168.1.20:70000/ABC123"))
        assertNull(JoinLinks.parse("cinepair://192.168.1.20:8987/ABC12"))
        assertNull(JoinLinks.parse("cinepair://bad host:8987/ABC123"))
        assertNull(JoinLinks.parse("https://192.168.1.20:8987/ABC123"))
        assertNull(JoinLinks.parse("https://cinepair.imlucky.me/j/ABC12"))
        assertNull(JoinLinks.parse("https://evil.example/j/ABC123"))
    }

    @Test
    fun parsesUniversalRelayLink() {
        val target = requireNotNull(JoinLinks.parse("https://cinepair.imlucky.me/j/abc123"))
        assertNull(target.host)
        assertEquals(8987, target.port)
        assertEquals("ABC123", target.code)
    }

    @Test
    fun parsesUniversalLanLinkWithHostHint() {
        val target = requireNotNull(JoinLinks.parse("https://cinepair.imlucky.me/j/ABC123?h=192.168.1.20:8987"))
        assertEquals("192.168.1.20", target.host)
        assertEquals(8987, target.port)
        assertEquals("ABC123", target.code)
    }

    @Test
    fun aBadHostHintFallsBackToTheRelay() {
        val target = requireNotNull(JoinLinks.parse("https://cinepair.imlucky.me/j/ABC123?h=bad%20host:8987"))
        assertNull(target.host)
        assertEquals("ABC123", target.code)
    }

    @Test
    fun encodeLocalThenParseRoundTrips() {
        val target = JoinTarget(code = "abc123", host = "192.168.1.20", port = 8987)
        val raw = JoinLinks.encode(target)
        assertEquals("https://cinepair.imlucky.me/j/ABC123?h=192.168.1.20:8987", raw)
        assertEquals(target.copy(code = "ABC123"), JoinLinks.parse(raw))
    }

    @Test
    fun encodeRelayThenParseRoundTrips() {
        val target = JoinTarget(code = "abc123")
        val raw = JoinLinks.encode(target)
        assertEquals("https://cinepair.imlucky.me/j/ABC123", raw)
        assertEquals(target.copy(code = "ABC123"), JoinLinks.parse(raw))
    }

    @Test
    fun describeMatchesTheProvenShareCopy() {
        assertEquals(
            "192.168.1.20:8987  ·  ABC123",
            JoinLinks.describe(JoinTarget(code = "ABC123", host = "192.168.1.20")),
        )
        assertEquals(
            "ABC123",
            JoinLinks.describe(JoinTarget(code = "abc123")),
        )
    }
}
