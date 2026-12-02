package com.axolet.tandem.images

import com.axolet.tandem.data.OkHttpTransport
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Headers for artwork CDNs. Cloudflare fronts `images.metahub.space` and rejects the default
 * `okhttp/x.y` agent with a 403 on some networks, which is why posters stayed blank on the phone
 * while catalog JSON (which always sent Tandem's own agent from [OkHttpTransport]) loaded fine.
 * Images identify the same way, and the small variant is retried when the medium one is refused.
 *
 * Tandem only ever names itself: the agent and the referrer are its own, never another client's.
 * A CDN that refuses this app is one to fall back on, not one to get past.
 */
internal class ImageHeadersInterceptor : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request().newBuilder()
            .header("User-Agent", OkHttpTransport.USER_AGENT)
            // No AVIF: coil3 only decodes it with the separate coil-avif module, which this
            // build does not ship, so advertising it could turn a poster into a grey box.
            .header("Accept", "image/webp,image/apng,image/*,*/*;q=0.8")
            .header("Referer", REFERER)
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
        /** The app's own site: an honest referrer that hotlink rules accept. */
        const val REFERER = "https://tandem.axolet.com/"

        private val REFUSED = setOf(403, 404, 410)
    }
}
