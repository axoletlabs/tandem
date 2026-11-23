package com.imluckii.cinepair

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Cache
import okhttp3.OkHttpClient
import coil3.ImageLoader
import coil3.SingletonImageLoader
import com.imluckii.cinepair.data.StorageAudit
import com.imluckii.cinepair.images.PosterImageLoader

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class CinepairApplication : Application(), SingletonImageLoader.Factory {
    val imageLoader: ImageLoader by lazy { PosterImageLoader.create(this, client) }

    override fun newImageLoader(context: Context): ImageLoader = imageLoader

    private val _online = MutableStateFlow(true)

    /** Default-network reachability, used for room-liveness banners. */
    val online: StateFlow<Boolean> = _online.asStateFlow()

    /** One HTTP cache, so Settings can size and clear exactly what OkHttp keeps. */
    val httpCache: Cache by lazy { Cache(File(cacheDir, "http"), 32L * 1024 * 1024) }

    val storageAudit: StorageAudit by lazy { StorageAudit(this, httpCache) }

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cache(httpCache)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    val player: ExoPlayer by lazy {
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent("Cinepair/${BuildConfig.VERSION_NAME}")
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(45_000)
            .setAllowCrossProtocolRedirects(true)
        ExoPlayer.Builder(
            this,
            // A device without a working hardware decoder for this codec should quietly fall
            // back to a software one instead of failing the film.
            androidx.media3.exoplayer.DefaultRenderersFactory(this).setEnableDecoderFallback(true),
        )
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(this, http)))
            // Start on a quarter-second of media instead of ExoPlayer's default full second: on a
            // torrent the first frame is what the user is waiting for, and the engine keeps
            // filling behind it. The rebuffer gate stays short for the same reason.
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(4_000, 30_000, 250, 1_000)
                    .build(),
            )
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
                setHandleAudioBecomingNoisy(true)
                setWakeMode(C.WAKE_MODE_LOCAL)
            }
    }

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(ConnectivityManager::class.java)
        if (manager != null) {
            _online.value = manager.hasInternet()
            runCatching {
                manager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) { _online.value = true }
                    override fun onLost(network: Network) { _online.value = manager.hasInternet() }
                    override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                        _online.value = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    }
                })
            }
        }
        // A crash or a force-stop can leave a torrent folder behind. No engine is running yet,
        // so every instance folder at startup is stale and safe to delete.
        Thread({
            runCatching {
                File(cacheDir, "standalone").listFiles()
                    ?.filter { it.isDirectory && it.name.startsWith("instance-") }
                    ?.forEach { it.deleteRecursively() }
            }
        }, "cinepair-cache-sweep").apply { isDaemon = true }.start()
    }

    private fun ConnectivityManager.hasInternet(): Boolean {
        val active = activeNetwork ?: return false
        return getNetworkCapabilities(active)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }
}
