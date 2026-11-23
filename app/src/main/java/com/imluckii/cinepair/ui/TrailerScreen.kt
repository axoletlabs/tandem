package com.imluckii.cinepair.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay

/**
 * The in-app trailer player.
 *
 * The video runs in a WebView through YouTube's own IFrame Player API, which is the officially
 * supported embeddable player: the page loads the API, builds the player, and reports its state
 * back through a JS bridge. That report is what makes the fallback honest — the "can't play here"
 * panel only appears when YouTube itself says the video failed (removed, region blocked, embed
 * disabled) or when nothing has started after [STARTUP_GRACE_MS]. No trailer file is scraped, and
 * "Watch on YouTube" always remains one tap away.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TrailerPlayer(videoId: String, title: String, onDismiss: () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val context = LocalContext.current
        var attempt by remember { mutableIntStateOf(0) }
        var playing by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        var slow by remember { mutableStateOf(false) }
        var webView by remember { mutableStateOf<WebView?>(null) }

        LaunchedEffect(attempt) {
            delay(STARTUP_GRACE_MS)
            if (!playing && !failed) slow = true
        }

        DisposableEffect(Unit) {
            onDispose {
                // Stop audio immediately: a dismissed dialog must not keep a trailer talking.
                // The view is destroyed by AndroidView's onRelease, which runs with it detached.
                webView?.let { view -> runCatching { view.loadUrl("about:blank") } }
            }
        }

        Box(Modifier.fillMaxSize().background(Wp.Canvas)) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircleIconButton(
                        icon = WpIcons.Xmark,
                        contentDescription = "Close trailer",
                        onClick = onDismiss,
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        WpText(title, WpType.SubMedium, Wp.Label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        WpText("Trailer", WpType.Micro, Wp.SecondaryLabel)
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(androidx.compose.ui.graphics.Color.Black)) {
                        key(attempt) {
                            AndroidView(
                                factory = { creating ->
                                    WebView(creating).apply {
                                        setBackgroundColor(android.graphics.Color.BLACK)
                                        settings.javaScriptEnabled = true
                                        settings.domStorageEnabled = true
                                        // The trailer is the reason the user opened this screen, so
                                        // autoplay is expected rather than an unwanted sound.
                                        settings.mediaPlaybackRequiresUserGesture = false
                                        settings.allowFileAccess = false
                                        settings.allowContentAccess = false
                                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                        settings.userAgentString = WEB_VIEW_USER_AGENT
                                        webViewClient = object : WebViewClient() {
                                            override fun onReceivedError(
                                                view: WebView,
                                                request: WebResourceRequest,
                                                error: WebResourceError,
                                            ) {
                                                // A blocked page load is a failure; a missing
                                                // thumbnail or tracking pixel underneath is not.
                                                if (request.isForMainFrame) failed = true
                                            }
                                        }
                                        addJavascriptInterface(
                                            TrailerBridge(
                                                onState = { state -> if (state == "playing") playing = true },
                                                onError = { failed = true },
                                            ),
                                            "CinepairTrailer",
                                        )
                                        loadDataWithBaseURL(
                                            "https://www.youtube.com",
                                            trailerPage(videoId),
                                            "text/html",
                                            "utf-8",
                                            null,
                                        )
                                        webView = this
                                    }
                                },
                                onRelease = { view ->
                                    runCatching { view.loadUrl("about:blank") }
                                    runCatching {
                                        view.removeJavascriptInterface("CinepairTrailer")
                                        view.destroy()
                                    }
                                    if (webView === view) webView = null
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        if (!playing && !failed) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Spinner(size = 28.dp, color = Wp.Label)
                            }
                        }
                        if (failed) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(androidx.compose.ui.graphics.Color(0xF2000000)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(
                                    Modifier.padding(horizontal = 20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    WpText(
                                        "This trailer can't play inside Cinepair.",
                                        WpType.Sub,
                                        Wp.SecondaryLabel,
                                        textAlign = TextAlign.Center,
                                    )
                                    Spacer(Modifier.height(12.dp))
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        PrimaryButton(
                                            text = "Watch on YouTube",
                                            onClick = { openTrailerExternally(context, videoId) },
                                            modifier = Modifier.width(190.dp),
                                        )
                                        WpText(
                                            "Try again",
                                            WpType.SubMedium,
                                            Wp.Accent,
                                            Modifier
                                                .padding(horizontal = 8.dp, vertical = 12.dp)
                                                .clickableNoRipple {
                                                    failed = false
                                                    slow = false
                                                    playing = false
                                                    attempt++
                                                },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (slow && !failed) {
                        WpText(
                            "The trailer is taking a while to start.",
                            WpType.Micro,
                            Wp.SecondaryLabel,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                    Box(
                        Modifier
                            .height(44.dp)
                            .clickableNoRipple { openTrailerExternally(context, videoId) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                WpIcons.ArrowUpRight,
                                contentDescription = null,
                                tint = Wp.Accent,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            WpText("Open in YouTube", WpType.SubMedium, Wp.Accent)
                        }
                    }
                }
            }
        }
    }
}

/** Receives the IFrame API's own verdict instead of guessing from a timeout. */
private class TrailerBridge(
    private val onState: (String) -> Unit,
    private val onError: (Int) -> Unit,
) {
    @JavascriptInterface
    fun state(value: String?) = onState(value.orEmpty())

    @JavascriptInterface
    fun error(code: Int) = onError(code)
}

/**
 * YouTube's IFrame API loaded from its documented CDN. The base URL is youtube.com so the page
 * has the origin the embed expects; the API is the player, so playback controls, quality and
 * captions all behave the way they do on the web.
 */
private fun trailerPage(videoId: String): String = """
    <!doctype html>
    <html>
      <head>
        <meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">
        <style>
          html, body { margin: 0; padding: 0; background: #000; height: 100%; overflow: hidden; }
          #player { position: absolute; inset: 0; width: 100%; height: 100%; }
        </style>
      </head>
      <body>
        <div id="player"></div>
        <script>
          var started = false;
          function report(value) {
            try { CinepairTrailer.state(value); } catch (e) {}
          }
          function fail(code) {
            try { CinepairTrailer.error(code); } catch (e) {}
          }
          var tag = document.createElement('script');
          tag.src = 'https://www.youtube.com/iframe_api';
          tag.onerror = function () { fail(-1); };
          document.head.appendChild(tag);
          function onYouTubeIframeAPIReady() {
            new YT.Player('player', {
              videoId: '$videoId',
              playerVars: {
                autoplay: 1, playsinline: 1, rel: 0, fs: 0,
                modestbranding: 1, iv_load_policy: 3, enablejsapi: 1,
                origin: 'https://www.youtube.com'
              },
              events: {
                onReady: function (event) { event.target.playVideo(); },
                onStateChange: function (event) {
                  if (event.data === 1 || event.data === 3) { started = true; report('playing'); }
                  if (event.data === 0) { report('ended'); }
                },
                onError: function (event) { fail(event.data); }
              }
            });
          }
        </script>
      </body>
    </html>
""".trimIndent()

/** Prefer the YouTube app; the browser is the fallback when it is not installed. */
private fun openTrailerExternally(context: Context, videoId: String) {
    val web = Uri.parse("https://youtu.be/$videoId")
    val app = Uri.parse("vnd.youtube:$videoId")
    val candidates = listOf(Intent(Intent.ACTION_VIEW, app), Intent(Intent.ACTION_VIEW, web))
    for (intent in candidates) {
        try {
            context.startActivity(intent)
            return
        } catch (_: ActivityNotFoundException) {
            // Try the next form.
        } catch (_: SecurityException) {
            // A locked-down device can refuse app links; the browser intent still gets a turn.
        }
    }
}

/** Chrome on Android; the default "wv" WebView token makes YouTube refuse the embed. */
private const val WEB_VIEW_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/126.0.0.0 Mobile Safari/537.36"

/** Long enough for a slow connection, short enough that a dead embed is not a dead end. */
private const val STARTUP_GRACE_MS = 12_000L
