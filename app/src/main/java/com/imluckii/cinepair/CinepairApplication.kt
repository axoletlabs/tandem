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
import com.imluckii.cinepair.images.PosterImageLoader

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class CinepairApplication : Application(), SingletonImageLoader.Factory {
    val imageLoader: ImageLoader by lazy { PosterImageLoader.create(this, client) }

    override fun newImageLoader(context: Context): ImageLoader = imageLoader

    private val _online = MutableStateFlow(true)

    /** Default-network reachability, used for room-liveness banners. */
    val online: StateFlow<Boolean> = _online.asStateFlow()

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cache(Cache(File(cacheDir, "http"), 32L * 1024 * 1024))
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
        ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(this, http)))
            // Start on the first half-second instead of ExoPlayer's default full second: on a
            // torrent the first frame is what the user is waiting for, and the engine keeps
            // filling the 45s ceiling behind it. Rebuffer gate stays short for the same reason.
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(8_000, 45_000, 500, 1_500)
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
    }

    private fun ConnectivityManager.hasInternet(): Boolean {
        val active = activeNetwork ?: return false
        return getNetworkCapabilities(active)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }
}
