package com.imluckii.cinepair.images

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Small, cheap record of artwork traffic. Rows stay blank when a poster cannot load, so this is
 * the only way to tell a dead CDN apart from a dead request path without a debugger attached.
 */
object ImageDiagnostics {

    data class Failure(val host: String, val reason: String, val atMillis: Long)

    data class Snapshot(
        val loaded: Int = 0,
        val failed: Int = 0,
        val lastFailure: Failure? = null,
    ) {
        /** `null` when nothing has been attempted yet. */
        val summary: String?
            get() = when {
                loaded == 0 && failed == 0 -> null
                failed == 0 -> "$loaded loaded"
                loaded == 0 -> "0 loaded · ${failed} failed"
                else -> "$loaded of ${loaded + failed} loaded"
            }
    }

    private val mutable = MutableStateFlow(Snapshot())
    val state: StateFlow<Snapshot> = mutable.asStateFlow()

    fun succeeded() {
        mutable.value = mutable.value.let { it.copy(loaded = it.loaded + 1) }
    }

    fun failed(url: String, reason: String) {
        val host = runCatching { java.net.URI(url).host }.getOrNull().orEmpty().ifBlank { "unknown" }
        mutable.value = mutable.value.let {
            it.copy(
                failed = it.failed + 1,
                lastFailure = Failure(host, reason, SystemClock.elapsedRealtime()),
            )
        }
    }

    fun reset() {
        mutable.value = Snapshot()
    }
}
