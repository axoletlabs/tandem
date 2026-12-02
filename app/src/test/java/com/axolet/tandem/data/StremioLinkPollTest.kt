package com.axolet.tandem.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The QR sign-in wait: the rhythm, the deadline, dropped reads and that cancel really stops it. */
class StremioLinkPollTest {

    @Test
    fun firstReadComesAfterTwoAndAHalfSecondsThenEveryFive() {
        val policy = StremioLinkPollPolicy()
        assertEquals(2_500L, policy.delayBefore(0))
        assertEquals(5_000L, policy.delayBefore(1))
        assertEquals(5_000L, policy.delayBefore(9))
    }

    @Test
    fun returnsTheSessionKeyWhenStremioApproves() = runTest {
        var reads = 0
        val result = awaitLinkApproval("9NSA", read = {
            reads += 1
            if (reads < 3) StremioLinkRead.Pending else StremioLinkRead.AuthKey("session-key")
        })
        assertEquals(StremioLinkRead.AuthKey("session-key"), result)
        // Two pending reads at 2.5 s and 5 s, then the key on the third read.
        assertEquals(3, reads)
        assertEquals(12_500L, testScheduler.currentTime)
    }

    @Test
    fun givesUpAfterFiveMinutesWithReadableCopy() = runTest {
        var reads = 0
        val result = awaitLinkApproval("9NSA", read = {
            reads += 1
            StremioLinkRead.Pending
        })
        assertEquals(
            StremioLinkRead.Failed("Stremio never confirmed this sign-in. Try again."),
            result,
        )
        // The last read lands just inside the five-minute window; the next pause would pass it.
        assertTrue(testScheduler.currentTime in 295_000L..305_000L)
        assertTrue(reads > 1)
    }

    @Test
    fun aFinalErrorStopsTheWait() = runTest {
        var reads = 0
        val result = awaitLinkApproval("9NSA", read = {
            reads += 1
            StremioLinkRead.Failed("Stremio couldn't confirm this sign-in.")
        })
        assertEquals(StremioLinkRead.Failed("Stremio couldn't confirm this sign-in."), result)
        assertEquals(1, reads)
    }

    @Test
    fun oneUnreachableReadDoesNotEndTheWait() = runTest {
        var reads = 0
        val result = awaitLinkApproval("9NSA", read = {
            reads += 1
            if (reads == 1) {
                StremioLinkRead.Unreachable("Couldn't reach Stremio.")
            } else {
                StremioLinkRead.AuthKey("session-key")
            }
        })
        assertEquals(StremioLinkRead.AuthKey("session-key"), result)
        assertEquals(2, reads)
    }

    @Test
    fun threeUnreachableReadsInARowFailWithTheReadableMessage() = runTest {
        var reads = 0
        val result = awaitLinkApproval("9NSA", read = {
            reads += 1
            StremioLinkRead.Unreachable("Couldn't reach Stremio. Check your connection and try again.")
        })
        assertEquals(
            StremioLinkRead.Failed("Couldn't reach Stremio. Check your connection and try again."),
            result,
        )
        assertEquals(3, reads)
    }

    @Test
    fun anAnsweredReadResetsTheUnreachableCount() = runTest {
        val script = listOf(
            StremioLinkRead.Unreachable("dropped"),
            StremioLinkRead.Unreachable("dropped"),
            StremioLinkRead.Pending,
            StremioLinkRead.Unreachable("dropped"),
            StremioLinkRead.Unreachable("dropped"),
            StremioLinkRead.AuthKey("session-key"),
        )
        var index = 0
        val result = awaitLinkApproval("9NSA", read = { script[index++] })
        assertEquals(StremioLinkRead.AuthKey("session-key"), result)
        assertEquals(6, index)
    }

    @Test
    fun cancellationPropagatesInsteadOfBecomingAFailure() = runTest {
        var cancelled = false
        val job = launch {
            try {
                awaitLinkApproval("9NSA", read = { StremioLinkRead.Pending })
            } catch (e: CancellationException) {
                cancelled = true
                throw e
            }
        }
        advanceTimeBy(3_000)
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertTrue(cancelled)
    }
}
