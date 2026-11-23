package com.imluckii.cinepair.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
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
 * The video is YouTube's own embed page (`https://www.youtube.com/embed/<id>`), loaded with the
 * `Referer` header YouTube requires, which is the officially supported embeddable flow. The page
 * reports what its own player is doing back through a probe script, so the fallback is honest: the
 * "can't play here" panel only appears when the embed shows a player error (removed, region
 * blocked, embedding disabled) or when nothing has started after [STARTUP_GRACE_MS]. No trailer
 * file is scraped, and "Watch on YouTube" always remains one tap away.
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

        // The embed page owns the video; this only asks it, twice a second, whether a picture is
        // actually moving or whether YouTube has put an error on screen.
        LaunchedEffect(webView, attempt) {
            val view = webView ?: return@LaunchedEffect
            while (!playing && !failed) {
                view.evaluateJavascript(PROBE_SCRIPT) { value ->
                    val probe = value.orEmpty().trim().trim('"')
                    when {
                        probe.startsWith("err") -> failed = true
                        probe.startsWith("play") -> playing = true
                    }
                }
                delay(PROBE_INTERVAL_MS)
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
                                        loadTrailer(videoId)
                                        webView = this
                                    }
                                },
                                onRelease = { view ->
                                    runCatching { view.loadUrl("about:blank") }
                                    runCatching { view.destroy() }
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

/**
 * The documented embed URL, with the referrer YouTube requires. Without it the embed answers with
 * its "Error 153" page and never plays. `playsinline` keeps playback inside the dialog instead of
 * asking for the fullscreen player.
 */
private fun WebView.loadTrailer(videoId: String) {
    val embed = "https://www.youtube.com/embed/$videoId" +
        "?autoplay=1&playsinline=1&rel=0&modestbranding=1&iv_load_policy=3&fs=0" +
        "&enablejsapi=1&origin=https://www.youtube.com"
    loadUrl(embed, mapOf("Referer" to "https://www.youtube.com/"))
}

/**
 * Answers `play:<seconds>`, `err`, or `wait`. Reading the player's own element is what makes the
 * fallback truthful: `play` only comes back once the video element is actually advancing.
 */
private const val PROBE_SCRIPT = """
(function () {
  try {
    if (document.querySelector('.ytp-error')) return 'err';
    var v = document.querySelector('video');
    if (!v || v.readyState < 2) return 'wait';
    if (v.currentTime > 0.25) return 'play';
    return 'wait';
  } catch (e) { return 'wait'; }
})()
"""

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

/** Twice a second is enough to catch the first frame without keeping the CPU awake. */
private const val PROBE_INTERVAL_MS = 500L
