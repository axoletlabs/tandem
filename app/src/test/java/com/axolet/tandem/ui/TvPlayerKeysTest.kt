package com.axolet.tandem.ui

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Test

class TvPlayerKeysTest {
    @Test
    fun hiddenScrimMapsDpadToSeekAndVolumeAndCenterToPlayPause() {
        assertEquals(
            TvPlayerAction.SeekBy(-TV_SEEK_STEP_MS),
            resolveTvPlayerKey(KeyEvent.KEYCODE_DPAD_LEFT, scrimVisible = false, sheetOpen = false, hasError = false),
        )
        assertEquals(
            TvPlayerAction.SeekBy(+TV_SEEK_STEP_MS),
            resolveTvPlayerKey(KeyEvent.KEYCODE_DPAD_RIGHT, scrimVisible = false, sheetOpen = false, hasError = false),
        )
        assertEquals(
            TvPlayerAction.Volume(+1),
            resolveTvPlayerKey(KeyEvent.KEYCODE_DPAD_UP, scrimVisible = false, sheetOpen = false, hasError = false),
        )
        assertEquals(
            TvPlayerAction.Volume(-1),
            resolveTvPlayerKey(KeyEvent.KEYCODE_DPAD_DOWN, scrimVisible = false, sheetOpen = false, hasError = false),
        )
        assertEquals(
            TvPlayerAction.TogglePlayPause(revealScrim = true),
            resolveTvPlayerKey(KeyEvent.KEYCODE_DPAD_CENTER, scrimVisible = false, sheetOpen = false, hasError = false),
        )
        assertEquals(
            TvPlayerAction.ExitPlayer,
            resolveTvPlayerKey(KeyEvent.KEYCODE_BACK, scrimVisible = false, sheetOpen = false, hasError = false),
        )
    }

    @Test
    fun visibleScrimLetsDpadNavigateControlsAndBackHidesScrimFirst() {
        assertEquals(
            TvPlayerAction.PassThrough,
            resolveTvPlayerKey(KeyEvent.KEYCODE_DPAD_LEFT, scrimVisible = true, sheetOpen = false, hasError = false),
        )
        assertEquals(
            TvPlayerAction.PassThrough,
            resolveTvPlayerKey(KeyEvent.KEYCODE_DPAD_DOWN, scrimVisible = true, sheetOpen = false, hasError = false),
        )
        assertEquals(
            TvPlayerAction.HideScrim,
            resolveTvPlayerKey(KeyEvent.KEYCODE_BACK, scrimVisible = true, sheetOpen = false, hasError = false),
        )
        assertEquals(
            TvPlayerAction.ExitPlayer,
            resolveTvPlayerKey(KeyEvent.KEYCODE_BACK, scrimVisible = true, sheetOpen = false, hasError = true),
        )
    }

    @Test
    fun dedicatedRemoteKeysWorkInBothScrimStates() {
        for (visible in listOf(false, true)) {
            assertEquals(
                TvPlayerAction.TogglePlayPause(revealScrim = true),
                resolveTvPlayerKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, scrimVisible = visible, sheetOpen = false, hasError = false),
            )
            assertEquals(
                TvPlayerAction.SeekBy(+TV_FAST_SEEK_STEP_MS),
                resolveTvPlayerKey(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, scrimVisible = visible, sheetOpen = false, hasError = false),
            )
            assertEquals(
                TvPlayerAction.SeekBy(-TV_FAST_SEEK_STEP_MS),
                resolveTvPlayerKey(KeyEvent.KEYCODE_MEDIA_REWIND, scrimVisible = visible, sheetOpen = false, hasError = false),
            )
            assertEquals(
                TvPlayerAction.Volume(+1),
                resolveTvPlayerKey(KeyEvent.KEYCODE_VOLUME_UP, scrimVisible = visible, sheetOpen = false, hasError = false),
            )
            assertEquals(
                TvPlayerAction.Volume(-1),
                resolveTvPlayerKey(KeyEvent.KEYCODE_VOLUME_DOWN, scrimVisible = visible, sheetOpen = false, hasError = false),
            )
            assertEquals(
                TvPlayerAction.Volume(0),
                resolveTvPlayerKey(KeyEvent.KEYCODE_VOLUME_MUTE, scrimVisible = visible, sheetOpen = false, hasError = false),
            )
            assertEquals(
                TvPlayerAction.OpenSubtitles,
                resolveTvPlayerKey(KeyEvent.KEYCODE_CAPTIONS, scrimVisible = visible, sheetOpen = false, hasError = false),
            )
        }
        assertEquals(
            TvPlayerAction.ShowScrim,
            resolveTvPlayerKey(KeyEvent.KEYCODE_MENU, scrimVisible = false, sheetOpen = false, hasError = false),
        )
        assertEquals(
            TvPlayerAction.HideScrim,
            resolveTvPlayerKey(KeyEvent.KEYCODE_MENU, scrimVisible = true, sheetOpen = false, hasError = false),
        )
    }

    @Test
    fun openSheetReceivesAllKeysWithoutPlayerIntercepting() {
        assertEquals(
            TvPlayerAction.PassThrough,
            resolveTvPlayerKey(KeyEvent.KEYCODE_DPAD_LEFT, scrimVisible = false, sheetOpen = true, hasError = false),
        )
        assertEquals(
            TvPlayerAction.PassThrough,
            resolveTvPlayerKey(KeyEvent.KEYCODE_BACK, scrimVisible = true, sheetOpen = true, hasError = false),
        )
        assertEquals(
            TvPlayerAction.PassThrough,
            resolveTvPlayerKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, scrimVisible = false, sheetOpen = true, hasError = false),
        )
    }
}
