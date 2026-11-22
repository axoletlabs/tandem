package com.imluckii.watchparty

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.viewModels
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import com.imluckii.watchparty.ui.WatchPartyApp

val LocalInPictureInPicture = staticCompositionLocalOf { false }

class MainActivity : ComponentActivity() {
    private val model: WatchPartyViewModel by viewModels()
    private val inPip = androidx.compose.runtime.mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.BLACK),
        )
        setContent {
            CompositionLocalProvider(LocalInPictureInPicture provides inPip.value) { WatchPartyApp(model) }
        }
        lifecycleScope.launch {
            model.state.map { it.playback.visible && it.playback.expanded }.distinctUntilChanged().collect { expanded ->
                requestedOrientation = if (expanded) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_USER
            }
        }
        intent?.dataString?.let(model::joinRoom)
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
}
