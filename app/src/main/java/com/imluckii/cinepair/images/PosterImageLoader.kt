package com.imluckii.cinepair.images

import android.content.Context
import android.util.Log
import coil3.EventListener
import coil3.ImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.ConnectivityChecker
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.crossfade
import com.imluckii.cinepair.BuildConfig
import java.io.File
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath

/** One application-wide loader; explicit registration also survives release shrinking. */
object PosterImageLoader {
    @OptIn(ExperimentalCoilApi::class)
    fun create(
        context: Context,
        client: OkHttpClient,
        cacheDirectory: File = File(context.cacheDir, "image_cache"),
    ): ImageLoader = ImageLoader.Builder(context.applicationContext)
        .components {
            // Coil owns the encoded-image disk cache. Share OkHttp's connection pool,
            // dispatcher and TLS configuration without adding a second HTTP disk cache.
            add(
                OkHttpNetworkFetcherFactory(
                    callFactory = {
                        client.newBuilder()
                            .cache(null)
                            .addInterceptor(ImageHeadersInterceptor())
                            .addInterceptor(ImageRetryInterceptor())
                            .build()
                    },
                    // VPNs and some OEM network stacks can report no active internet network
                    // even when HTTPS works. Let the same HTTP stack as the catalog try the
                    // request; do not turn that hint into Coil's cache-only 504 response.
                    connectivityChecker = { ConnectivityChecker.ONLINE },
                ),
            )
        }
        .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.20).build() }
        .diskCache {
            DiskCache.Builder()
                .directory(cacheDirectory.toOkioPath())
                .maxSizeBytes(192L * 1024 * 1024)
                .build()
        }
        // Coil skips this transition for decoded memory-cache hits.
        .crossfade(180)
        .eventListener(object : EventListener() {
            override fun onSuccess(request: ImageRequest, result: SuccessResult) {
                ImageDiagnostics.succeeded()
                if (BuildConfig.DEBUG) Log.d(TAG, "Artwork loaded from ${result.dataSource}")
            }

            override fun onError(request: ImageRequest, result: ErrorResult) {
                val error = result.throwable
                ImageDiagnostics.failed(request.data.toString(), error.javaClass.simpleName)
                Log.w(TAG, "Artwork could not load (${error.javaClass.simpleName}) ${request.data}", error)
            }
        })
        .build()

    private const val TAG = "CinepairImages"
}
