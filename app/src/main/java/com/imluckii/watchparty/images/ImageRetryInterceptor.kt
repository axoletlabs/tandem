package com.imluckii.watchparty.images

import java.io.IOException
import java.io.InterruptedIOException
import okhttp3.Interceptor
import okhttp3.Response

/** A single retry for a brief CDN/connection failure; never retries a missing poster. */
internal class ImageRetryInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        for (attempt in 0..1) {
            val response = try {
                chain.proceed(chain.request())
            } catch (error: IOException) {
                if (attempt == 1 || chain.call().isCanceled() || Thread.currentThread().isInterrupted) throw error
                pause(250)
                continue
            }
            val retryHeader = response.header("Retry-After")
            val retryAfter = retryHeader?.toLongOrNull()
            if (attempt == 1 || response.code !in RETRYABLE || chain.call().isCanceled() ||
                (retryAfter != null && retryAfter > 1) ||
                (retryHeader != null && retryAfter == null)) return response
            response.close()
            pause(if (retryAfter == 1L) 1_000 else 250)
        }
        throw IOException("Image request did not complete.")
    }

    private fun pause(milliseconds: Long) {
        try { Thread.sleep(milliseconds) }
        catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException("Image request interrupted.").apply { initCause(error) }
        }
    }

    private companion object {
        val RETRYABLE = setOf(408, 429, 500, 502, 503, 504)
    }
}
