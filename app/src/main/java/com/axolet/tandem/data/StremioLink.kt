package com.axolet.tandem.data

import kotlinx.coroutines.delay

/**
 * One password-free sign-in attempt from Stremio's Link API, the flow the official Stremio
 * clients use. Nobody types a Stremio password in Tandem: the user approves [link] on Stremio's
 * own site and Tandem reads back the session key.
 *
 * [code] is the short code from the create call, [link] the https page that approves it and
 * [qrcode] the PNG Stremio renders for the same page. Tandem draws its own QR from [link].
 */
internal data class StremioLink(
    val code: String,
    val link: String,
    val qrcode: String = "",
)

/** The answer to one read of a link sign-in. */
internal sealed interface StremioLinkRead {
    /** Stremio knows the code but nobody has approved it yet (API error 101). */
    data object Pending : StremioLinkRead

    /** Somebody approved the code; this is the session key to sign in with. */
    data class AuthKey(val key: String) : StremioLinkRead

    /** Stremio didn't answer, or answered with something that isn't its API. Worth retrying. */
    data class Unreachable(val message: String) : StremioLinkRead

    /** A real API answer, already worded for the account sheet. The code is dead or refused. */
    data class Failed(val message: String) : StremioLinkRead
}

/**
 * How often a waiting link sign-in is read: every 2.5 s at first so a quick approval lands
 * almost at once, then every 5 s to stay gentle on Stremio, and never longer than five minutes.
 * Pure, so the rhythm is testable without a clock or a network.
 */
internal class StremioLinkPollPolicy(
    private val firstDelayMs: Long = FIRST_DELAY_MS,
    private val repeatDelayMs: Long = REPEAT_DELAY_MS,
    private val timeoutMs: Long = TIMEOUT_MS,
) {
    /** How long to wait before read number [attempt], counting from zero. */
    fun delayBefore(attempt: Int): Long = if (attempt <= 0) firstDelayMs else repeatDelayMs

    /** True once the waits alone have used up the whole window. */
    fun timedOut(waitedMs: Long): Boolean = waitedMs >= timeoutMs

    companion object {
        const val FIRST_DELAY_MS = 2_500L
        const val REPEAT_DELAY_MS = 5_000L
        const val TIMEOUT_MS = 5 * 60_000L
        const val TIMEOUT_MESSAGE = "Stremio never confirmed this sign-in. Try again."

        /** How many reads in a row may fail to reach Stremio before the wait gives up. */
        const val MAX_UNREACHABLE_READS = 3
    }
}

/**
 * Reads [code] until Stremio approves it, refuses it, or the five-minute window closes.
 *
 * A read that never reached Stremio is not an answer: a dropped request must not throw away a
 * code the user may be approving right now, so up to [StremioLinkPollPolicy.MAX_UNREACHABLE_READS]
 * in a row are retried and any answered read resets the count. A real API error stays final.
 *
 * Cancellation belongs to the caller: it arrives as the plain [kotlinx.coroutines.CancellationException]
 * from [delay] and is never caught here, so closing the sheet stops the wait at once.
 */
internal suspend fun awaitLinkApproval(
    code: String,
    read: suspend (String) -> StremioLinkRead,
    policy: StremioLinkPollPolicy = StremioLinkPollPolicy(),
): StremioLinkRead {
    var waited = 0L
    var attempt = 0
    var unreachable = 0
    while (true) {
        val pause = policy.delayBefore(attempt)
        waited += pause
        if (policy.timedOut(waited)) {
            return StremioLinkRead.Failed(StremioLinkPollPolicy.TIMEOUT_MESSAGE)
        }
        delay(pause)
        when (val result = read(code)) {
            StremioLinkRead.Pending -> {
                unreachable = 0
                attempt += 1
            }
            is StremioLinkRead.Unreachable -> {
                unreachable += 1
                if (unreachable >= StremioLinkPollPolicy.MAX_UNREACHABLE_READS) {
                    return StremioLinkRead.Failed(result.message)
                }
                attempt += 1
            }
            is StremioLinkRead.AuthKey -> return result
            is StremioLinkRead.Failed -> return result
        }
    }
}
