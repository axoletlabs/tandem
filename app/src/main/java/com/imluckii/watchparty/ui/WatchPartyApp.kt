package com.imluckii.watchparty.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.imluckii.watchparty.data.MediaItem
import com.imluckii.watchparty.LocalInPictureInPicture
import kotlinx.coroutines.delay

/**
 * Root shell owned by [WatchPartyModel]: tab content, detail and player overlays, sheets,
 * mini-player over the tab bar, and transient messages. The entry point for MainActivity.
 */
@Composable
fun WatchPartyApp(model: WatchPartyModel) {
    val state by model.state.collectAsStateWithLifecycle()
    val inPip = LocalInPictureInPicture.current
    val focusManager = LocalFocusManager.current
    LaunchedEffect(state.detail?.id, state.tab, state.playback.expanded, state.playback.visible) { focusManager.clearFocus() }

    CompositionLocalProvider(LocalMiniPlayerVisible provides (state.playback.visible && !state.playback.expanded)) {
    Box(Modifier.fillMaxSize().background(Wp.Canvas)) {
        when (state.tab) {
            AppTab.DISCOVER -> DiscoverScreen(model, state)
            AppTab.SEARCH -> SearchScreen(model, state)
            AppTab.PARTY -> TogetherScreen(model, state)
            AppTab.SETTINGS -> SettingsScreen(model, state)
        }

        val playerFullscreen = state.playback.visible && (state.playback.expanded || inPip)
        val detailVisible = (state.detail != null || state.loadingDetail) && !playerFullscreen
        var lastDetail by remember { mutableStateOf<MediaItem?>(null) }
        state.detail?.let { lastDetail = it }
        key(state.tab) { AnimatedVisibility(
            visible = detailVisible,
            enter = slideInHorizontally(tween(300, easing = FastOutSlowInEasing)) { it } +
                fadeIn(tween(200)),
            exit = slideOutHorizontally(tween(260, easing = FastOutSlowInEasing)) { it } +
                fadeOut(tween(180)),
        ) {
            DetailScreen(model, state, state.detail ?: lastDetail)
        } }

        // Full-screen player only when expanded; otherwise the mini row keeps it alive.
        AnimatedVisibility(
            visible = playerFullscreen,
            enter = slideInVertically(tween(300, easing = FastOutSlowInEasing)) { it } +
                fadeIn(tween(160)),
            exit = slideOutVertically(tween(260, easing = FastOutSlowInEasing)) { it } +
                fadeOut(tween(180)),
        ) {
            PlayerScreen(model, state)
        }

        if (!inPip) {
            SourceSheet(model, state)
            RoomSheet(model, state)
        }

        if (!playerFullscreen && !inPip) Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().zIndex(1f)) {
            if (state.playback.visible && !state.playback.expanded && !inPip) {
                MiniPlayerRow(model, state.playback)
            }
            // The detail push covers the tab bar; the mini row stays on top of it.
            if (!detailVisible || state.playback.visible) {
                TabBar(model, state.tab)
            }
        }

        if (!inPip) ToastOverlay(
            message = state.message,
            onTimeout = model::clearMessage,
            modifier = Modifier.align(Alignment.TopCenter),
        )

        // Back behavior: sheet first, then detail. Player handles its own back (minimize).
        BackHandler(enabled = state.sourceSheet && !state.playback.visible) { model.dismissSources() }
        BackHandler(enabled = detailVisible && !state.sourceSheet) { model.closeDetail() }
        BackHandler(enabled = state.roomSheet && !state.sourceSheet && !detailVisible && !state.playback.visible) {
            model.showRoom(false)
        }
    }
    }
}

/** Slim quiet bar above the tab bar while playback continues in the background. */
@Composable
private fun MiniPlayerRow(model: WatchPartyModel, playback: PlaybackUi) {
    Column(Modifier.fillMaxWidth().background(Wp.Canvas)) {
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(Wp.Separator))
        Row(
            Modifier
                .fillMaxWidth()
                .height(56.dp)
                .background(Wp.Group)
                .clickableNoRipple(model::expandPlayer)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Poster(
                playback.poster,
                Modifier
                    .padding(vertical = 8.dp)
                    .size(width = 30.dp, height = 40.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                WpText(playback.title, WpType.SubMedium, Wp.Label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (playback.sourceLabel.isNotBlank()) {
                    WpText(playback.sourceLabel, WpType.Micro, Wp.SecondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Icon(
                if (playback.playing) WpIcons.Pause else WpIcons.Play,
                contentDescription = if (playback.playing) "Pause" else "Play",
                tint = Wp.Label,
                modifier = Modifier
                    .size(WpMetrics.MinTouch)
                    .clickableNoRipple(model::togglePlayback)
                    .padding(12.dp),
            )
            Icon(
                WpIcons.Xmark,
                contentDescription = "Stop playback",
                tint = Wp.SecondaryLabel,
                modifier = Modifier
                    .size(WpMetrics.MinTouch)
                    .clickableNoRipple(model::closePlayer)
                    .padding(13.dp),
            )
        }
    }
}

/** Minimal bottom tab bar: hairline, four quiet items, accent when selected. */
@Composable
private fun TabBar(model: WatchPartyModel, selected: AppTab) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Wp.Canvas)
            .navigationBarsPadding(),
    ) {
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(Wp.Separator))
        Row(Modifier.fillMaxWidth().height(49.dp)) {
            TabItem("Discover", WpIcons.Discover, selected == AppTab.DISCOVER) { model.selectTab(AppTab.DISCOVER) }
            TabItem("Search", WpIcons.Search, selected == AppTab.SEARCH) { model.selectTab(AppTab.SEARCH) }
            TabItem("Together", WpIcons.Together, selected == AppTab.PARTY) { model.selectTab(AppTab.PARTY) }
            TabItem("Settings", WpIcons.Settings, selected == AppTab.SETTINGS) { model.selectTab(AppTab.SETTINGS) }
        }
    }
}

@Composable
private fun RowScope.TabItem(label: String, icon: ImageVector, isSelected: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val color = if (isSelected) Wp.Accent else Wp.SecondaryLabel
    Column(
        Modifier
            .weight(1f)
            .fillMaxSize()
            .selectable(selected = isSelected, role = Role.Tab, interactionSource = interaction, indication = null, onClick = onClick)
            .alpha(if (pressed) 0.4f else 1f)
            .padding(top = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = label, tint = color, modifier = Modifier.size(25.dp))
        Spacer(Modifier.height(3.dp))
        WpText(label, WpType.Caption, color, maxLines = 1, overflow = TextOverflow.Clip)
    }
}

/** Quiet graphite banner for transient model messages. */
@Composable
private fun ToastOverlay(message: String?, onTimeout: () -> Unit, modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf("") }
    if (message != null) shown = message
    LaunchedEffect(message) {
        if (message != null) {
            delay(3400)
            onTimeout()
        }
    }
    AnimatedVisibility(
        visible = message != null,
        modifier = modifier
            .statusBarsPadding()
            .padding(top = 10.dp),
        enter = fadeIn(tween(160)) + slideInVertically(tween(220)) { -it },
        exit = fadeOut(tween(200)),
    ) {
        Box(
            Modifier
                .clip(WpGroupShape)
                .background(Wp.Raised)
                .padding(horizontal = 16.dp, vertical = 11.dp),
        ) {
            WpText(shown, WpType.Sub, Wp.Label, textAlign = TextAlign.Center)
        }
    }
}

