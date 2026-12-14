package com.axolet.tandem

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.Player
import com.axolet.tandem.ui.TandemApp
import com.axolet.tandem.ui.Wp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

val LocalInPictureInPicture = staticCompositionLocalOf { false }

class MainActivity : ComponentActivity() {
    private val model: TandemViewModel by viewModels()
    private val inPip = androidx.compose.runtime.mutableStateOf(false)

    /** Mirrors the last requested immersive state so it can be re-applied after focus loss. */
    private var immersive = false

    private var playingListenerAttached = false

    /** Set by the draw listener so its posted removal runs exactly once. */
    private var firstFrameHandled = false

    /** TV devices disable auto-enter PiP and portrait rotation locks per TV quality rules. */
    private val tvDevice: Boolean by lazy { isTvDevice(this) }

    /**
     * PiP exists for one situation only: a film is playing on the Player screen. Browsing,
     * the detail page, a paused player and a closed player must never put the app in PiP.
     */
    private fun pipEligible(): Boolean {
        if (tvDevice) return false
        val playback = model.state.value.playback
        return playback.visible && playback.expanded && !playback.ended && playback.error == null &&
            model.player.isPlaying && !isFinishing
    }

    private val playingListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            updatePipParams()
        }
    }

    private val pipReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_PIP_TOGGLE -> {
                    model.togglePlayback()
                    updatePipParams()
                }
                ACTION_PIP_CLOSE -> {
                    model.closePlayer()
                    if (inPip.value) finishAndRemoveTask() else finish()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Wp.Canvas.toArgb()),
        )
        setContent {
            CompositionLocalProvider(LocalInPictureInPicture provides inPip.value) { TandemApp(model) }
        }
        ContextCompat.registerReceiver(
            this,
            pipReceiver,
            IntentFilter().apply {
                addAction(ACTION_PIP_TOGGLE)
                addAction(ACTION_PIP_CLOSE)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        awaitFirstContentFrame()
        lifecycleScope.launch {
            model.state.map { it.playback.visible }.distinctUntilChanged().collect { visible ->
                if (!visible && !immersive) return@collect
                if (visible && !playingListenerAttached) {
                    model.player.addListener(playingListener)
                    playingListenerAttached = true
                }
                if (!inPip.value) {
                    requestedOrientation = playbackOrientation(visible)
                }
                immersive = visible
                setPlayerImmersive(visible)
                // Closing the player or leaving it must also take PiP away, not just opening it.
                updatePipParams()
            }
        }
        // A sheet is its own window, and Android can hand the bars back when it opens. Hide them
        // again as soon as the player's sheet settles.
        lifecycleScope.launch {
            model.state.map { it.sourceSheet || it.roomSheet }.distinctUntilChanged().collect { open ->
                if (open && model.state.value.playback.visible) {
                    window.decorView.postDelayed({ setPlayerImmersive(true) }, 120L)
                }
            }
        }
        intent?.dataString?.let { raw ->
            model.handleJoinLink(raw)
            // Consume once so activity recreation does not replay the launch link.
            intent?.data = null
        }
    }

    /**
     * Runs once, after the first pixel is on screen. Nothing about the player, the room or an
     * update is needed to draw Discover, so none of it is allowed onto the launch path.
     *
     * A draw listener must not remove itself from inside `onDraw` (Android throws
     * IllegalStateException), and none of this work belongs inside the frame either, so the
     * listener only marks the frame and hands the rest to the next message. The flag keeps it
     * inert until that message lands.
     */
    private fun awaitFirstContentFrame() {
        val decor = window.decorView
        val observer = decor.viewTreeObserver
        val listener = object : android.view.ViewTreeObserver.OnDrawListener {
            override fun onDraw() {
                if (firstFrameHandled) return
                firstFrameHandled = true
                val self = this
                decor.post {
                    runCatching { observer.removeOnDrawListener(self) }
                    onFirstContentFrame()
                }
            }
        }
        observer.addOnDrawListener(listener)
    }

    /** The first frame is on screen: start the work that has no business in it. */
    private fun onFirstContentFrame() {
        com.axolet.tandem.util.Startup.mark("first frame")
        // Nothing here may take the app down: it all runs after the screen the user is looking
        // at. A failure is a missing update card or an unrestored room, not a crash.
        runCatching { model.onFirstFrame() }.onFailure {
            android.util.Log.e("TandemStartup", "first-frame work failed", it)
        }
        runCatching { reportFullyDrawn() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.dataString?.let(model::handleJoinLink)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // A dialog, a notification shade or a permission prompt hands the bars back; take them
        // away again as soon as the player owns the window once more.
        if (hasFocus && immersive) setPlayerImmersive(true)
    }

    override fun onResume() {
        super.onResume()
        model.onResume()
        if (playingListenerAttached) updatePipParams()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(pipReceiver) }
        if (playingListenerAttached) runCatching { model.player.removeListener(playingListener) }
        super.onDestroy()
    }

    /**
     * Home (or a task switch) enters PiP only from the Player screen while the film plays. A TV
     * has no PiP: leaving the app there stops the film, the same as Back in the player.
     */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (tvDevice) {
            if (model.state.value.playback.visible) model.minimizePlayer()
            return
        }
        if (pipEligible()) {
            runCatching { enterPictureInPictureMode(buildPipParams()) }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip.value = isInPictureInPictureMode
        if (isInPictureInPictureMode) {
            // PiP owns the window shape; leaving sensor-landscape here would fight it.
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_USER
            setPlayerImmersive(false)
        } else {
            immersive = model.state.value.playback.visible
            requestedOrientation = playbackOrientation(immersive, newConfig)
            setPlayerImmersive(immersive)
        }
        updatePipParams()
    }

    private fun playbackOrientation(visible: Boolean, configuration: Configuration = resources.configuration): Int =
        if (!tvDevice && visible && configuration.smallestScreenWidthDp < 600 && !isInMultiWindowMode) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_USER
        }

    /**
     * True fullscreen while the player is open: both system bars go away and a swipe only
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

    /**
     * Rebuild the PiP shape and its controls from the live player state. When PiP is not
     * allowed, the activity pushes a no-op parameter set so Android neither offers nor
     * auto-enters PiP; this is what makes the entry points above the only ones.
     */
    private fun updatePipParams() {
        if (tvDevice) return
        runCatching { setPictureInPictureParams(buildPipParams()) }
    }

    private fun buildPipParams(): PictureInPictureParams {
        val eligible = pipEligible()
        val builder = PictureInPictureParams.Builder()
        if (!eligible) {
            // No actions, no auto-enter: PiP stays off until a film is actually playing again.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                builder.setAutoEnterEnabled(false)
                builder.setSeamlessResizeEnabled(false)
            }
            return builder.build()
        }
        val video = model.player.videoSize
        val ratio = if (video.width > 0 && video.height > 0) {
            Rational(video.width, video.height)
        } else {
            Rational(16, 9)
        }
        val playing = model.player.isPlaying
        val toggle = RemoteAction(
            Icon.createWithResource(
                this,
                if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
            ),
            if (playing) "Pause" else "Play",
            if (playing) "Pause" else "Play",
            pipPendingIntent(ACTION_PIP_TOGGLE, 1),
        )
        val close = RemoteAction(
            Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
            "Close",
            "Close",
            pipPendingIntent(ACTION_PIP_CLOSE, 2),
        )
        builder
            .setAspectRatio(ratio)
            .setActions(listOf(toggle, close))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Swiping home enters PiP in the same animation instead of a hard cut.
            builder.setAutoEnterEnabled(true)
            builder.setSeamlessResizeEnabled(true)
        }
        return builder.build()
    }

    private fun pipPendingIntent(action: String, requestCode: Int): PendingIntent =
        PendingIntent.getBroadcast(
            this,
            requestCode,
            Intent(action).setPackage(packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private companion object {
        const val ACTION_PIP_TOGGLE = "com.axolet.tandem.PIP_TOGGLE"
        const val ACTION_PIP_CLOSE = "com.axolet.tandem.PIP_CLOSE"
    }
}
