package com.axolet.tandem.ui

import android.content.Context
import android.media.AudioManager
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** Seek steps for TV remote keys: 10s on D-pad, 30s on dedicated FF/RW keys. */
internal const val TV_SEEK_STEP_MS = 10_000L
internal const val TV_FAST_SEEK_STEP_MS = 30_000L

/** Scrim stays visible for 5s of idle playback on TV; any D-pad press resets the timer. */
internal const val TV_SCRIM_TIMEOUT_MS = 5_000L

/** Pure outcome of a hardware remote key while the TV player is open. */
internal sealed interface TvPlayerAction {
    /** Leave the event to Compose focus / the active control (still resets the scrim timeout). */
    data object PassThrough : TvPlayerAction
    /** Seek relative to the current position; [showScrim] stays false for D-pad quick seeks. */
    data class SeekBy(val deltaMs: Long) : TvPlayerAction
    /** Adjust media volume: +1 raises, -1 lowers, 0 toggles mute. */
    data class Volume(val direction: Int) : TvPlayerAction
    /** Toggle play/pause; optionally reveal the scrim with Play/Pause focused. */
    data class TogglePlayPause(val revealScrim: Boolean) : TvPlayerAction
    /** Explicit media play or pause key. */
    data class SetPlaying(val play: Boolean) : TvPlayerAction
    /** Show the player scrim without changing play/pause state. */
    data object ShowScrim : TvPlayerAction
    /** Hide the player scrim without stopping playback. */
    data object HideScrim : TvPlayerAction
    /** Open the subtitle track picker directly (Captions key). */
    data object OpenSubtitles : TvPlayerAction
    /** Exit playback and return to the previous screen. */
    data object ExitPlayer : TvPlayerAction
}

/**
 * Pure key map for the Android TV player, unit-tested independently of Android views.
 *
 * When a track/source/room sheet is open, keys pass straight through to the sheet.
 * When the scrim is hidden, D-pad Left/Right seek 10s, D-pad Up/Down adjust volume, Select toggles
 * play/pause and reveals controls, Menu shows controls without pausing, and Back exits playback.
 * When the scrim is visible, Back hides the scrim first, dedicated media/volume keys work at any
 * time, and D-pad keys navigate the scrim controls.
 */
internal fun resolveTvPlayerKey(
    keyCode: Int,
    scrimVisible: Boolean,
    sheetOpen: Boolean,
    hasError: Boolean,
): TvPlayerAction {
    if (sheetOpen) return TvPlayerAction.PassThrough

    // Dedicated volume and media keys work regardless of scrim visibility.
    when (keyCode) {
        AndroidKeyEvent.KEYCODE_VOLUME_UP -> return TvPlayerAction.Volume(+1)
        AndroidKeyEvent.KEYCODE_VOLUME_DOWN -> return TvPlayerAction.Volume(-1)
        AndroidKeyEvent.KEYCODE_VOLUME_MUTE -> return TvPlayerAction.Volume(0)
        AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> return TvPlayerAction.TogglePlayPause(revealScrim = true)
        AndroidKeyEvent.KEYCODE_MEDIA_PLAY -> return TvPlayerAction.SetPlaying(play = true)
        AndroidKeyEvent.KEYCODE_MEDIA_PAUSE -> return TvPlayerAction.SetPlaying(play = false)
        AndroidKeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> return TvPlayerAction.SeekBy(+TV_FAST_SEEK_STEP_MS)
        AndroidKeyEvent.KEYCODE_MEDIA_REWIND -> return TvPlayerAction.SeekBy(-TV_FAST_SEEK_STEP_MS)
        AndroidKeyEvent.KEYCODE_CAPTIONS -> return TvPlayerAction.OpenSubtitles
        AndroidKeyEvent.KEYCODE_MENU, AndroidKeyEvent.KEYCODE_INFO ->
            return if (scrimVisible) TvPlayerAction.HideScrim else TvPlayerAction.ShowScrim
    }

    if (keyCode == AndroidKeyEvent.KEYCODE_BACK || keyCode == AndroidKeyEvent.KEYCODE_ESCAPE) {
        return if (scrimVisible && !hasError) TvPlayerAction.HideScrim else TvPlayerAction.ExitPlayer
    }

    if (!scrimVisible && !hasError) {
        return when (keyCode) {
            AndroidKeyEvent.KEYCODE_DPAD_LEFT -> TvPlayerAction.SeekBy(-TV_SEEK_STEP_MS)
            AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> TvPlayerAction.SeekBy(+TV_SEEK_STEP_MS)
            AndroidKeyEvent.KEYCODE_DPAD_UP -> TvPlayerAction.Volume(+1)
            AndroidKeyEvent.KEYCODE_DPAD_DOWN -> TvPlayerAction.Volume(-1)
            AndroidKeyEvent.KEYCODE_DPAD_CENTER,
            AndroidKeyEvent.KEYCODE_ENTER,
            AndroidKeyEvent.KEYCODE_NUMPAD_ENTER,
            AndroidKeyEvent.KEYCODE_SPACE,
            -> TvPlayerAction.TogglePlayPause(revealScrim = true)
            else -> TvPlayerAction.PassThrough
        }
    }

    return TvPlayerAction.PassThrough
}

internal data class TvVolumeState(
    val fraction: Float,
    val muted: Boolean,
) {
    val percent: Int get() = if (muted) 0 else (fraction * 100f).toInt().coerceIn(0, 100)
}

/** Adjusts STREAM_MUSIC volume via AudioManager without showing conflicting system chrome. */
internal fun adjustTvVolume(context: Context, direction: Int): TvVolumeState {
    val audio = context.getSystemService(AudioManager::class.java) ?: return TvVolumeState(0.5f, false)
    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    runCatching {
        val adjust = when {
            direction > 0 -> AudioManager.ADJUST_RAISE
            direction < 0 -> AudioManager.ADJUST_LOWER
            else -> AudioManager.ADJUST_TOGGLE_MUTE
        }
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, adjust, 0)
    }
    val current = audio.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, max)
    val muted = runCatching { audio.isStreamMute(AudioManager.STREAM_MUSIC) }.getOrDefault(false) || current == 0
    return TvVolumeState(fraction = current.toFloat() / max.toFloat(), muted = muted)
}

/** Compact on-screen seek puff ("-10s" / "+10s") shown when seeking with the remote. */
@Composable
internal fun TvSeekPuff(
    deltaMs: Long?,
    targetPositionMs: Long,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = deltaMs != null,
        modifier = modifier,
        enter = fadeIn(tween(100)),
        exit = fadeOut(tween(180)),
    ) {
        val step = deltaMs ?: 0L
        val forward = step >= 0L
        val seconds = kotlin.math.abs(step) / 1000L
        val label = if (forward) "+${seconds}s" else "-${seconds}s"
        Row(
            Modifier
                .testTag("tv-seek-puff")
                .clip(WpGroupShape)
                .background(Wp.Raised.copy(alpha = 0.92f))
                .border(1.dp, Wp.Label.copy(alpha = 0.14f), WpGroupShape)
                .padding(horizontal = 22.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                if (forward) WpIcons.Fwd15 else WpIcons.Back15,
                contentDescription = null,
                tint = Wp.Accent,
                modifier = Modifier.size(26.dp),
            )
            Column {
                WpText(label, WpType.Title, Wp.Label)
                WpText(formatTvClock(targetPositionMs), WpType.Micro, Wp.SecondaryLabel)
            }
        }
    }
}

/** Compact volume bar pill shown inside the TV overscan margin when adjusting volume with the remote. */
@Composable
internal fun TvVolumeHud(
    volume: TvVolumeState?,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = volume != null,
        modifier = modifier,
        enter = fadeIn(tween(100)),
        exit = fadeOut(tween(200)),
    ) {
        val current = volume ?: return@AnimatedVisibility
        Row(
            Modifier
                .testTag("tv-volume-hud")
                .clip(WpGroupShape)
                .background(Wp.Raised.copy(alpha = 0.92f))
                .border(1.dp, Wp.Label.copy(alpha = 0.14f), WpGroupShape)
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                WpIcons.Audio,
                contentDescription = null,
                tint = if (current.muted) Wp.SecondaryLabel else Wp.Accent,
                modifier = Modifier.size(22.dp),
            )
            Box(
                Modifier
                    .width(120.dp)
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(Wp.Tertiary),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(if (current.muted) 0f else current.fraction.coerceIn(0f, 1f))
                        .height(6.dp)
                        .clip(CircleShape)
                        .background(Wp.Accent),
                )
            }
            WpText(
                if (current.muted) "Muted" else "${current.percent}%",
                WpType.SubMedium,
                Wp.Label,
            )
        }
    }
}

/** Quiet buffering line when the scrim is hidden on TV so torrent startup reads cleanly. */
@Composable
internal fun TvBufferingBadge(
    status: String?,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = !status.isNullOrBlank(),
        modifier = modifier,
        enter = fadeIn(tween(140)),
        exit = fadeOut(tween(180)),
    ) {
        Row(
            Modifier
                .testTag("tv-buffering-badge")
                .clip(RoundedCornerShape(14.dp))
                .background(Wp.Canvas.copy(alpha = 0.82f))
                .border(0.5.dp, Wp.Label.copy(alpha = 0.12f), RoundedCornerShape(14.dp))
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Spinner(size = 18.dp, color = Wp.Accent)
            WpText(status.orEmpty(), WpType.Sub, Wp.Label, maxLines = 1)
        }
    }
}

private fun formatTvClock(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val seconds = total % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%d:%02d".format(minutes, seconds)
}
