package com.imluckii.cinepair

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Bundle
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.viewModels
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import com.imluckii.cinepair.ui.CinepairApp

val LocalInPictureInPicture = staticCompositionLocalOf { false }

class MainActivity : ComponentActivity() {
    private val model: CinepairViewModel by viewModels()
    private val inPip = androidx.compose.runtime.mutableStateOf(false)

    /** Mirrors the last requested immersive state so it can be re-applied after focus loss. */
    private var immersive = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK),
        )
        setContent {
            CompositionLocalProvider(LocalInPictureInPicture provides inPip.value) { CinepairApp(model) }
        }
        lifecycleScope.launch {
            model.state.map { it.playback.visible && it.playback.expanded }.distinctUntilChanged().collect { expanded ->
                requestedOrientation = if (expanded) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_USER
                immersive = expanded
                setPlayerImmersive(expanded)
            }
        }
        intent?.dataString?.let(model::joinRoom)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // A dialog, a notification shade or a permission prompt hands the bars back; take them
        // away again as soon as the player owns the window once more.
        if (hasFocus && immersive) setPlayerImmersive(true)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.dataString?.let(model::joinRoom)
    }

    override fun onResume() {
        super.onResume()
        model.onResume()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (model.state.value.playback.visible && model.player.playWhenReady && !isFinishing) {
            val video = model.player.videoSize
            val ratio = if (video.width > 0 && video.height > 0) Rational(video.width, video.height) else Rational(16, 9)
            runCatching { enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(ratio).build()) }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip.value = isInPictureInPictureMode
    }

    /**
     * True fullscreen while the player is expanded: both system bars go away and a swipe only
     * brings them back transiently, so the picture owns the whole display.
     */
    private fun setPlayerImmersive(immersive: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (immersive) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
}
