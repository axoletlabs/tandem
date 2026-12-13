package com.axolet.tandem.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.delay

/**
 * The trailer as a flyout over the detail page: a 16:9 player in the app's sheet, so the page
 * behind keeps its scroll position. The sheet is a modal one on purpose: its window owns Back, so
 * a press closes the trailer instead of leaving the detail page, and the WebView's own fullscreen
 * view can sit above it.
 */
@Composable
internal fun TrailerFlyout(videoIds: List<String>, title: String, onDismiss: () -> Unit) {
    WpSheet(onDismiss = onDismiss) { sheet ->
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = WpMetrics.ScreenMargin, end = 6.dp)
                .padding(bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                WpText("Trailer", WpType.Micro, Wp.SecondaryLabel)
                WpText(title, WpType.SubMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButtonPlain(
                icon = WpIcons.Xmark,
                contentDescription = "Close trailer",
                tint = Wp.Label,
                onClick = { sheet.close() },
                size = WpMetrics.MinTouch,
                glyph = 17.dp,
                tooltip = "Close",
            )
        }
        // Square media block: a WebView is a real view and does not follow Compose's rounded clip.
        // 16:9 unless the sheet is too short to hold it whole, then it shortens rather than clip.
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val videoWidth = minOf(maxWidth, maxHeight * 0.86f * (16f / 9f))
            TrailerPlayer(videoIds, title, Modifier.width(videoWidth).aspectRatio(16f / 9f))
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
internal fun TrailerPlayer(videoIds: List<String>, title: String, modifier: Modifier = Modifier) {
    var candidate by remember(videoIds) { mutableIntStateOf(0) }
    var unavailable by remember(videoIds) { mutableStateOf(false) }
    val videoId = videoIds.getOrNull(candidate) ?: return
    Box(modifier.background(Wp.Canvas), contentAlignment = Alignment.Center) {
        if (unavailable) {
            val context = LocalContext.current
            Column(
                Modifier.padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                WpText("Trailer unavailable", WpType.Title, textAlign = TextAlign.Center)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuietButton("Try again", onClick = {
                        candidate = 0
                        unavailable = false
                    })
                    QuietButton("Open YouTube", onClick = {
                        openTrailerLink(context, Uri.parse("https://youtu.be/$videoId"))
                    })
                }
            }
        } else {
            key(videoId) {
                TrailerEmbed(videoId, title, onFailure = { code ->
                    if (code in listOf(2, 5, 100, 101, 150) && candidate < videoIds.lastIndex) {
                        candidate++
                    } else {
                        unavailable = true
                    }
                })
            }
        }
    }
}

private data class FullscreenVideo(val view: View, val callback: WebChromeClient.CustomViewCallback)

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun TrailerEmbed(videoId: String, title: String, onFailure: (Int?) -> Unit) {
    var webView by remember { mutableStateOf<WebView?>(null) }
    var status by remember { mutableStateOf("loading") }
    var fullscreen by remember { mutableStateOf<FullscreenVideo?>(null) }
    val fail by rememberUpdatedState(onFailure)
    val exitFullscreen: () -> Unit = {
        val active = fullscreen
        fullscreen = null
        active?.callback?.onCustomViewHidden()
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { context ->
                WebView(context).apply {
                    setBackgroundColor(Color.BLACK)
                    clipToOutline = true
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    webViewClient = object : WebViewClient() {
                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                            if (request.isForMainFrame) status = "error"
                        }

                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            if (!request.isForMainFrame) return false
                            if (request.hasGesture() && request.url.scheme == "https") {
                                openTrailerLink(context, request.url)
                            }
                            return true
                        }
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                            if (fullscreen != null) {
                                callback.onCustomViewHidden()
                            } else {
                                fullscreen = FullscreenVideo(view, callback)
                            }
                        }

                        override fun onHideCustomView() = exitFullscreen()
                    }
                    webView = this
                    loadTrailer(videoId)
                }
            },
            onRelease = { view ->
                exitFullscreen()
                webView = null
                view.stopLoading()
                view.destroy()
            },
            modifier = Modifier.fillMaxSize(),
        )
        if (status == "loading") Spinner(color = Wp.Label)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        webView?.evaluateJavascript("window.trailerPlayer?.pauseVideo?.()", null)
        webView?.onPause()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { webView?.onResume() }

    DisposableEffect(Unit) { onDispose { exitFullscreen() } }

    LaunchedEffect(webView) {
        val view = webView ?: return@LaunchedEffect
        val loadDeadline = SystemClock.elapsedRealtime() + 20_000
        var readySince = 0L
        while (status != "playing" && !status.startsWith("error")) {
            val now = SystemClock.elapsedRealtime()
            if (status == "loading" && now >= loadDeadline) {
                status = "error"
                break
            }
            if (status == "ready") {
                if (readySince == 0L) readySince = now
                // Stop polling if autoplay stays blocked or paused, avoiding endless JS round-trips.
                else if (now - readySince >= 10_000) break
            }
            view.evaluateJavascript("window.trailerStatus") { result ->
                if (!status.startsWith("error") && result != null && result != "null") {
                    status = result.trim('"')
                }
            }
            delay(350)
        }
        if (status.startsWith("error")) {
            val code = status.substringAfter(":", "").toIntOrNull()
            android.util.Log.w("TandemTrailer", "Could not load trailer $videoId (YouTube code $code)")
            fail(code)
        }
    }

    fullscreen?.let { active -> TrailerFullscreen(active.view, title, exitFullscreen) }
}

/** Show WebView's own fullscreen view so YouTube keeps the same playback position and controls. */
@Composable
private fun TrailerFullscreen(video: View, title: String, onDismiss: () -> Unit) {
    val activity = LocalActivity.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val backPreview = remember { Animatable(0f) }
        DialogBackDispatcher {
            GestureBack(
                enabled = true,
                onProgress = { backPreview.snapTo(it) },
                onCancel = { backPreview.animateTo(0f, tween(180, easing = FastOutSlowInEasing)) },
                onCommit = {
                    backPreview.animateTo(1f, tween(150, easing = FastOutSlowInEasing))
                    onDismiss()
                },
            )
        }
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        DisposableEffect(activity, window) {
            val previousOrientation = activity?.requestedOrientation
            if (activity != null && activity.resources.configuration.smallestScreenWidthDp < 600 &&
                !activity.isInMultiWindowMode
            ) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
            if (window != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    window.attributes = window.attributes.apply {
                        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                window.setDimAmount(0.55f)
                val bars = WindowCompat.getInsetsController(window, window.decorView)
                bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                bars.hide(WindowInsetsCompat.Type.systemBars())
            }
            onDispose {
                if (previousOrientation != null) activity.requestedOrientation = previousOrientation
            }
        }
        AndroidView(
            factory = { context ->
                FrameLayout(context).apply {
                    setBackgroundColor(Color.BLACK)
                    ViewCompat.setAccessibilityPaneTitle(this, "$title trailer")
                    (video.parent as? ViewGroup)?.removeView(video)
                    addView(video, FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ))
                }
            },
            onRelease = { it.removeAllViews() },
            modifier = Modifier.fillMaxSize().graphicsLayer {
                val progress = backPreview.value
                scaleX = 1f - 0.12f * progress
                scaleY = scaleX
                alpha = 1f - 0.6f * progress
            },
        )
    }
}

private fun WebView.loadTrailer(videoId: String) {
    // Defense in depth: callers already validate the 11-character YouTube ID, but never
    // interpolate unescaped characters into inline JavaScript.
    val safeId = videoId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(20)
    // YouTube expects an HTTPS referrer whose host is the installed app's ID.
    val origin = "https://${context.packageName}"
    val html = """
        <!doctype html>
        <html>
        <head>
          <meta name="viewport" content="width=device-width, initial-scale=1">
          <meta name="referrer" content="strict-origin-when-cross-origin">
          <style>
            html,body{margin:0;background:#000;overflow:hidden}
            #trailer{position:fixed;inset:0;width:100%;height:100%;border:0}
          </style>
        </head>
        <body>
          <div id="trailer"></div>
          <script>
            window.trailerStatus = 'loading';
            function onYouTubeIframeAPIReady() {
              window.trailerPlayer = new YT.Player('trailer', {
                videoId: '$safeId',
                playerVars: {autoplay: 1, playsinline: 1, rel: 0, origin: '$origin'},
                events: {
                  onReady: function() { window.trailerStatus = 'ready'; },
                  onAutoplayBlocked: function() { window.trailerStatus = 'ready'; },
                  onStateChange: function(e) {
                    if (e.data === YT.PlayerState.PLAYING) window.trailerStatus = 'playing';
                  },
                  onError: function(e) { window.trailerStatus = 'error:' + e.data; }
                },
              });
            }
          </script>
          <script src="https://www.youtube.com/iframe_api" async></script>
        </body>
        </html>
    """.trimIndent()
    loadDataWithBaseURL("$origin/", html, "text/html", "UTF-8", null)
}

private fun openTrailerLink(context: Context, url: Uri) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url))
    } catch (_: ActivityNotFoundException) {
        // The trailer remains visible when this device has no browser.
    }
}
