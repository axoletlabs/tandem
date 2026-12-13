package com.axolet.tandem.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal class JoinLinksTest {

    @Test
    fun parsesLocalUri() {
        val target = requireNotNull(JoinLinks.parse("tandem://192.168.1.20:8987/ABC123"))
        assertEquals("192.168.1.20", target.host)
        assertEquals(8987, target.port)
        assertEquals("ABC123", target.code)
    }

    @Test
    fun parsesLocalUriCaseInsensitivelyAndNormalisesCode() {
        val target = requireNotNull(JoinLinks.parse("TANDEM://Living-Room.local:9000/abc123"))
        assertEquals("Living-Room.local", target.host)
        assertEquals(9000, target.port)
        assertEquals("ABC123", target.code)
    }

    @Test
    fun parsesRelayQr() {
        val target = requireNotNull(JoinLinks.parse("tandem://join/ABC123"))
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
        assertNull(JoinLinks.parse("tandem://192.168.1.20:0/ABC123"))
        assertNull(JoinLinks.parse("tandem://192.168.1.20:70000/ABC123"))
        assertNull(JoinLinks.parse("tandem://192.168.1.20:8987/ABC12"))
        assertNull(JoinLinks.parse("tandem://bad host:8987/ABC123"))
        assertNull(JoinLinks.parse("https://192.168.1.20:8987/ABC123"))
        assertNull(JoinLinks.parse("https://tandem.axolet.com/j/ABC12"))
        assertNull(JoinLinks.parse("https://evil.example/j/ABC123"))
    }

    @Test
    fun parsesUniversalRelayLink() {
        val target = requireNotNull(JoinLinks.parse("https://tandem.axolet.com/j/abc123"))
        assertNull(target.host)
        assertEquals(8987, target.port)
        assertEquals("ABC123", target.code)
    }

    @Test
    fun parsesUniversalLanLinkWithHostHint() {
        val target = requireNotNull(JoinLinks.parse("https://tandem.axolet.com/j/ABC123?h=192.168.1.20:8987"))
        assertEquals("192.168.1.20", target.host)
        assertEquals(8987, target.port)
        assertEquals("ABC123", target.code)
    }

    @Test
    fun aBadHostHintFallsBackToTheRelay() {
        val target = requireNotNull(JoinLinks.parse("https://tandem.axolet.com/j/ABC123?h=bad%20host:8987"))
        assertNull(target.host)
        assertEquals("ABC123", target.code)
    }

    @Test
    fun aLinkMayOnlyNameANeighbourAsTheHost() {
        for (host in listOf("192.168.1.20", "10.0.2.2", "172.16.0.3", "172.31.255.1", "100.64.7.9", "Living-Room.local", "box.home.arpa", "nas.localdomain", "mytv.local.", "livingroom")) {
            assertTrue(host, JoinLinks.isLanHost(host))
        }
        // This phone itself, the local link, and anything out on the internet.
        for (host in listOf(
            "127.0.0.1", "0.0.0.0", "169.254.10.1", "8.8.8.8", "172.32.0.1", "172.15.0.1", "100.128.0.1",
            "evil.example", "example.com", "localhost", "192.168.1.20.evil.example", "010.0.0.1", "256.1.1.1",
            "", ".local", "2001:db8::1", "192.168.1.20:8987",
        )) {
            assertFalse(host, JoinLinks.isLanHost(host))
        }
    }

    @Test
    fun aLinkThatNamesAnotherHostIsNotAFollowableLink() {
        assertNull(JoinLinks.parse("tandem://evil.example:8987/ABC123"))
        assertNull(JoinLinks.parse("tandem://127.0.0.1:8987/ABC123"))
        assertNull(JoinLinks.parse("tandem://8.8.8.8:8987/ABC123"))
        assertNull(JoinLinks.parse("8.8.8.8:8987 ABC123"))
        // The hint is only advisory, so a bad one leaves the room code to be reached by relay.
        val hinted = requireNotNull(JoinLinks.parse("https://tandem.axolet.com/j/ABC123?h=evil.example:8987"))
        assertNull(hinted.host)
        assertEquals("ABC123", hinted.code)
        // A plain-HTTP address is not the verified link, wherever it points.
        assertNull(JoinLinks.parse("http://tandem.axolet.com/j/ABC123"))
    }

    @Test
    fun encodeLocalThenParseRoundTrips() {
        val target = JoinTarget(code = "abc123", host = "192.168.1.20", port = 8987)
        val raw = JoinLinks.encode(target)
        assertEquals("https://tandem.axolet.com/j/ABC123?h=192.168.1.20:8987", raw)
        assertEquals(target.copy(code = "ABC123"), JoinLinks.parse(raw))
    }

    @Test
    fun encodeRelayThenParseRoundTrips() {
        val target = JoinTarget(code = "abc123")
        val raw = JoinLinks.encode(target)
        assertEquals("https://tandem.axolet.com/j/ABC123", raw)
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
