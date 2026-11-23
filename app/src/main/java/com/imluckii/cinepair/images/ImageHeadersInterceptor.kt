package com.imluckii.cinepair.images

import okhttp3.Interceptor
import okhttp3.Response

/**
 * Headers for artwork CDNs. Cloudflare fronts `images.metahub.space` and rejects the default
 * `okhttp/x.y` agent with a 403 on some networks, which is why posters stayed blank on the phone
 * while catalog JSON (which always sent a real UA from [com.imluckii.cinepair.data.HttpTransport])
 * loaded fine. Send the same identifying headers for images and retry the small variant when the
 * medium one is refused.
 */
internal class ImageHeadersInterceptor : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request().newBuilder()
            .header("User-Agent", USER_AGENT)
            // No AVIF: coil3 only decodes it with the separate coil-avif module, which this
            // build does not ship, so advertising it could turn a poster into a grey box.
            .header("Accept", "image/webp,image/apng,image/*,*/*;q=0.8")
            .header("Referer", "https://web.stremio.com/")
            .build()

        val response = chain.proceed(request)
        if (response.code !in REFUSED || !request.url.host.contains("metahub")) return response

        // Same poster at the smaller size is a different object on the CDN and often still there.
        val fallback = request.url.newBuilder()
            .encodedPath(request.url.encodedPath.replace("/poster/medium/", "/poster/small/"))
            .build()
        if (fallback == request.url) return response
        response.close()
        return chain.proceed(request.newBuilder().url(fallback).build())
    }

    companion object {
        /** A desktop-ish agent: some CDNs block unknown clients outright. */
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Cinepair) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/124.0 Mobile Safari/537.36"

        private val REFUSED = setOf(403, 404, 410)
    }
}
