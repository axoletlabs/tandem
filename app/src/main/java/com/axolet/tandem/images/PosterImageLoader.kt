package com.axolet.tandem.images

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
import com.axolet.tandem.BuildConfig
import com.axolet.tandem.data.Ipv4FirstDns
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import okhttp3.Dispatcher
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath

/** One application-wide loader; explicit registration also survives release shrinking. */
object PosterImageLoader {
    /**
     * Artwork is fetched through its own OkHttp client, so it can never evict catalog JSON from
     * the shared HTTP cache. Ten in flight, eight per host: the CDN is HTTP/2 and a rail of
     * posters otherwise loads in four to six serialised waves. Decode two at a time to keep
     * simultaneous disk hits and hardware uploads from competing with Discover's layout.
     */
    @OptIn(ExperimentalCoilApi::class)
    fun create(
        context: Context,
        client: OkHttpClient,
        cacheDirectory: File = File(context.cacheDir, "image_cache"),
    ): ImageLoader {
        val dispatcher = Dispatcher().apply {
            maxRequests = 10
            maxRequestsPerHost = 8
        }
        val imageClient = client.newBuilder()
            .cache(null)
            .dns(Ipv4FirstDns(logHosts = true))
            .dispatcher(dispatcher)
            .callTimeout(20, TimeUnit.SECONDS)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .addInterceptor(ImageHeadersInterceptor())
            .addInterceptor(ImageRetryInterceptor())
            .eventListenerFactory(ImageNetworkTiming.factory())
            .build()
        return ImageLoader.Builder(context.applicationContext)
            .decoderCoroutineContext(Dispatchers.IO.limitedParallelism(2))
            .components {
                add(
                    OkHttpNetworkFetcherFactory(
                        callFactory = { imageClient },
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
                    .maxSizeBytes(64L * 1024 * 1024)
                    .build()
            }
            // Coil skips this transition for decoded memory-cache hits.
            .crossfade(120)
            .eventListener(object : EventListener() {
                override fun onSuccess(request: ImageRequest, result: SuccessResult) {
                    ImageDiagnostics.succeeded()
                    if (BuildConfig.DEBUG) Log.d(TAG, "Artwork loaded from ${result.dataSource}")
                }

                override fun onError(request: ImageRequest, result: ErrorResult) {
                    val error = result.throwable
                    // Host and path only: an addon can put a key in an artwork URL's query, and
                    // an HTTP exception's message can carry that full URL too.
                    val where = request.data.toString().toHttpUrlOrNull()?.let { it.host + it.encodedPath } ?: "artwork"
                    ImageDiagnostics.failed(where, error.javaClass.simpleName)
                    if (BuildConfig.DEBUG) {
                        Log.w(TAG, "Artwork could not load (${error.javaClass.simpleName}) $where", error)
                    } else {
                        Log.w(TAG, "Artwork could not load (${error.javaClass.simpleName}) $where")
                    }
                }
            })
            .build()
    }

    private const val TAG = "TandemImages"
}
