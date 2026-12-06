package com.axolet.tandem

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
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
import com.axolet.tandem.data.Ipv4FirstDns
import com.axolet.tandem.data.StorageAudit
import com.axolet.tandem.images.PosterImageLoader
import com.axolet.tandem.telemetry.Telemetry

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class TandemApplication : Application(), SingletonImageLoader.Factory {
    val imageLoader: ImageLoader by lazy { PosterImageLoader.create(this, client) }

    override fun newImageLoader(context: Context): ImageLoader = imageLoader

    private val _online = MutableStateFlow(true)

    /** Default-network reachability, used for room-liveness banners. */
    val online: StateFlow<Boolean> = _online.asStateFlow()

    /** One HTTP cache, so Settings can size and clear exactly what OkHttp keeps. */
    val httpCache: Cache by lazy { Cache(File(cacheDir, "http"), 16L * 1024 * 1024) }

    val storageAudit: StorageAudit by lazy {
        StorageAudit(this, httpCache) { imageLoader.diskCache?.clear() }
    }

    /** Usage counts: a random install ID, app opens and watch time. Built on first use. */
    val telemetry: Telemetry by lazy { Telemetry(this, client) }

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cache(httpCache)
            // Artwork proved that this carrier black-holes IPv6 to the Stremio CDN while IPv4
            // answers instantly; the catalog and relay paths get the same order.
            .dns(Ipv4FirstDns())
            // Six catalog rails go to one host on the first screen; OkHttp's default of five
            // per host queues the sixth behind everything that came before it.
            .dispatcher(
                okhttp3.Dispatcher().apply {
                    maxRequests = 16
                    maxRequestsPerHost = 10
                },
            )
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    @Volatile private var playerRef: ExoPlayer? = null

    /**
     * Build the player on first playback use and share it with the playback service. Discover
     * does not need to load Media3 or wait for the player factory.
     */
    fun player(): ExoPlayer {
        playerRef?.let { return it }
        synchronized(this) {
            playerRef?.let { return it }
            return buildPlayer().also { playerRef = it }
        }
    }

    /** Kept for call sites that already hold a player before anything is playing. */
    val player: ExoPlayer get() = player()

    private fun buildPlayer(): ExoPlayer {
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent("Tandem/${BuildConfig.VERSION_NAME}")
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(90_000)
            .setAllowCrossProtocolRedirects(true)
        val player = ExoPlayer.Builder(
            this,
            // A device without a working hardware decoder for this codec should quietly fall
            // back to a software one instead of failing the film.
            androidx.media3.exoplayer.DefaultRenderersFactory(this).setEnableDecoderFallback(true),
        )
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(this, http)))
            .setLoadControl(
                DefaultLoadControl.Builder()
                    // Start on a quarter second of media instead of ExoPlayer's default full
                    // second: on a torrent the first frame is what the user is waiting for, and
                    // the engine keeps filling behind it. Afterwards keep a deep buffer, because
                    // a measured 22 second torrent stall at 0:19 was invisible to a shallow one
                    // and turned the first half-minute of a film into a spinner.
                    .setBufferDurationsMs(15_000, 60_000, 250, 3_000)
                    .build(),
            )
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build().apply {
                // Never let audio focus decide whether the film plays. While a call is up
                // Android refuses (or delays) a media app's focus request, and ExoPlayer turns a
                // refused request into "do not play": the stream stays muted with the clock
                // stopped, so a play tap mid-call looked like a dead player. The attributes
                // still pick the media stream, we just stop asking for the call's focus.
                setAudioAttributes(
                    AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
                    false,
                )
                setHandleAudioBecomingNoisy(true)
                setWakeMode(C.WAKE_MODE_LOCAL)
            }
        return player
    }

    override fun onCreate() {
        super.onCreate()
        com.axolet.tandem.util.Startup.mark("application")
        // Usage counts: one open event each time the app comes to the foreground, and a flush of
        // the queue on the way out. Nothing here may stop a launch.
        runCatching {
            ProcessLifecycleOwner.get().lifecycle.addObserver(LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_START -> telemetry.appForeground()
                    Lifecycle.Event.ON_STOP -> telemetry.appBackground()
                    else -> Unit
                }
            })
        }
        // Warm the catalog, artwork and fonts needed by the first screen.
        Thread({
            android.os.Trace.beginSection("tandem-warm")
            try {
                runCatching { client }
                runCatching { imageLoader }
                // Resolve Inter here so the first text draw does not pay for four typefaces.
                runCatching {
                    // preload is suspending; this is already a background thread, so blocking
                    // here costs nothing on the path to the first frame.
                    kotlinx.coroutines.runBlocking {
                        androidx.compose.ui.text.font.createFontFamilyResolver(this@TandemApplication)
                            .preload(com.axolet.tandem.ui.Inter)
                    }
                }
            } finally {
                android.os.Trace.endSection()
            }
            observeConnectivity()
        }, "tandem-warmup").apply { isDaemon = true }.start()
    }

    private fun observeConnectivity() {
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
