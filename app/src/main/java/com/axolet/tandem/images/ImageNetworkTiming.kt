package com.axolet.tandem.images

import android.os.SystemClock
import android.util.Log
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import okhttp3.Call
import okhttp3.Connection
import okhttp3.EventListener
import okhttp3.Protocol

/**
 * Answers "why is the artwork slow" from the phone itself, one logcat line per slow fetch.
 * `adb logcat -s TandemImages` then shows whether the time went into DNS, connecting (and to
 * which address family), the first byte, or the transfer. Quiet for the common fast image.
 */
internal class ImageNetworkTiming : EventListener() {

    private var startedAt = 0L
    private var connectStartedAt = 0L
    private var address: String? = null
    private var connected = false
    private var firstByteAt = 0L

    override fun callStart(call: Call) {
        startedAt = SystemClock.elapsedRealtime()
        connectStartedAt = startedAt
    }

    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
        connectStartedAt = SystemClock.elapsedRealtime()
        address = inetSocketAddress.address?.hostAddress
    }

    override fun secureConnectStart(call: Call) {
        // Included in the connect span on purpose: TLS setup is part of "getting a connection".
    }

    override fun connectEnd(
        call: Call,
        inetSocketAddress: InetSocketAddress,
        proxy: Proxy,
        protocol: Protocol?,
    ) {
        connected = true
        val elapsed = SystemClock.elapsedRealtime() - connectStartedAt
        if (elapsed >= SLOW_CONNECT_MS) {
            Log.i(
                TAG,
                "artwork connect ${call.request().url.host} ${address ?: "?"} took ${elapsed} ms",
            )
        }
    }

    override fun connectFailed(
        call: Call,
        inetSocketAddress: InetSocketAddress,
        proxy: Proxy,
        protocol: Protocol?,
        ioe: IOException,
    ) {
        val elapsed = SystemClock.elapsedRealtime() - connectStartedAt
        Log.w(
            TAG,
            "artwork connect ${call.request().url.host} ${inetSocketAddress.address?.hostAddress} " +
                "failed after ${elapsed} ms: ${ioe.javaClass.simpleName} ${ioe.message.orEmpty()}",
        )
    }

    override fun connectionAcquired(call: Call, connection: Connection) {
        // A pooled HTTP/2 connection skips connect entirely: that is the healthy case.
        if (!connected) address = connection.route().socketAddress.address?.hostAddress
    }

    override fun responseHeadersStart(call: Call) {
        firstByteAt = SystemClock.elapsedRealtime()
    }

    override fun callEnd(call: Call) {
        val total = SystemClock.elapsedRealtime() - startedAt
        if (total < SLOW_CALL_MS) return
        val wait = if (firstByteAt > 0) firstByteAt - startedAt else -1
        Log.i(
            TAG,
            "artwork slow ${call.request().url.host} total ${total} ms, " +
                "headers $wait ms, ${if (connected) "new connection" else "pooled"}",
        )
    }

    override fun callFailed(call: Call, ioe: IOException) {
        if (call.isCanceled()) return
        Log.w(TAG, "artwork failed ${call.request().url.host}: ${ioe.javaClass.simpleName} ${ioe.message.orEmpty()}")
    }

    companion object {
        /** One fresh timing listener per call; the fields are not shared between requests. */
        fun factory(): EventListener.Factory = EventListener.Factory { ImageNetworkTiming() }

        private const val TAG = "TandemImages"
        const val SLOW_CONNECT_MS = 700L
        const val SLOW_CALL_MS = 1_500L
    }
}
