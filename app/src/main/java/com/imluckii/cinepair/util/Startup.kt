package com.imluckii.cinepair.util

import android.os.SystemClock
import android.util.Log

/**
 * One place for honest startup numbers. Every mark is one logcat line against process start,
 * so a phone recording can answer "how long did the feed take" without a profiler.
 * `adb logcat -s CinepairStartup`.
 */
object Startup {
    private val beganAt = SystemClock.elapsedRealtime()

    fun mark(name: String) {
        Log.i(TAG, "$name at +${SystemClock.elapsedRealtime() - beganAt} ms")
    }

    inline fun <T> section(name: String, block: () -> T): T {
        android.os.Trace.beginSection(name)
        return try {
            block()
        } finally {
            android.os.Trace.endSection()
        }
    }

    private const val TAG = "CinepairStartup"
}
