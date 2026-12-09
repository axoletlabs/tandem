package com.axolet.tandem.sync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GuestRequestTest {

    private val received = 1_000_000L

    @Test
    fun askExpiresAfterThirtySeconds() {
        val request = GuestRequest(id = "c1", kind = "pause", receivedAt = received)
        assertFalse(request.isExpired(received))
        assertFalse(request.isExpired(received + 29_999L))
        assertTrue(request.isExpired(received + GUEST_REQUEST_TIMEOUT_MS))
        assertTrue(request.isExpired(received + 60_000L))
    }
}
