package com.imluckii.cinepair.ui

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
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.imluckii.cinepair.data.MediaItem
import com.imluckii.cinepair.LocalInPictureInPicture
import com.imluckii.cinepair.sync.GuestRequest
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Root shell owned by [CinepairModel]: tab content, detail and player overlays, sheets, and
 * transient messages. There is no mini-player: leaving the player ends that playback, and a
 * playing film either owns the screen or lives in PiP.
 */
@Composable
fun CinepairApp(model: CinepairModel) {
    val state by model.state.collectAsStateWithLifecycle()
    val inPip = LocalInPictureInPicture.current
    val focusManager = LocalFocusManager.current
    LaunchedEffect(state.detail?.id, state.tab, state.playback.visible) { focusManager.clearFocus() }

    // Hoisted so switching tabs does not throw the feed's scroll position away with the subtree.
    val discoverList = androidx.compose.runtime.saveable.rememberSaveable(
        saver = androidx.compose.foundation.lazy.LazyListState.Saver,
    ) { androidx.compose.foundation.lazy.LazyListState() }
    Box(Modifier.fillMaxSize().background(Wp.Canvas)) {
        when (state.tab) {
            AppTab.DISCOVER -> DiscoverScreen(model, state, discoverList)
            AppTab.SEARCH -> SearchScreen(model, state)
            AppTab.PARTY -> TogetherScreen(model, state)
            AppTab.SETTINGS -> SettingsScreen(model, state)
        }

        val playerFullscreen = state.playback.visible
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
            // The detail push covers the tab bar.
            if (!detailVisible) {
                TabBar(model, state.tab)
            }
        }

        if (!inPip) ToastOverlay(
            message = state.message,
            onTimeout = model::clearMessage,
            modifier = Modifier.align(Alignment.TopCenter),
        )

        if (!inPip) RequestToast(model, state.requestToast, Modifier.align(Alignment.TopCenter))

        // Back behavior: sheet first, then detail. Player handles its own back (minimize).
        BackHandler(enabled = state.sourceSheet) { model.dismissSources() }
        BackHandler(enabled = detailVisible && !state.sourceSheet) { model.closeDetail() }
        BackHandler(enabled = state.roomSheet && !state.sourceSheet && !detailVisible && !state.playback.visible) {
            model.showRoom(false)
        }
    }
}

/** Minimal bottom tab bar: hairline, four quiet items, accent when selected. */
@Composable
private fun TabBar(model: CinepairModel, selected: AppTab) {
    var lastSearchTap by remember { mutableLongStateOf(0L) }
    Column(
        Modifier
            .fillMaxWidth()
            .background(Wp.Canvas)
            .navigationBarsPadding(),
    ) {
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(Wp.Separator))
        Row(Modifier.fillMaxWidth().height(49.dp)) {
            TabItem("Discover", WpIcons.Discover, selected == AppTab.DISCOVER) { model.selectTab(AppTab.DISCOVER) }
            TabItem("Search", WpIcons.Search, selected == AppTab.SEARCH) {
                // A second tap on Search hands the field focus and the keyboard.
                val now = System.currentTimeMillis()
                if (selected == AppTab.SEARCH || now - lastSearchTap < 400L) {
                    model.focusSearch()
                } else {
                    model.selectTab(AppTab.SEARCH)
                }
                lastSearchTap = now
            }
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

/**
 * Host nudge for the newest guest ask: who asked, what they asked for, and both answers inline.
 * It hides itself after a few seconds or on an upward flick; either way the ask stays in the
 * Together tray, so nothing is lost by letting the toast go.
 */
@Composable
private fun RequestToast(model: CinepairModel, request: GuestRequest?, modifier: Modifier = Modifier) {
    if (request == null) return
    var drag by remember(request.id) { mutableFloatStateOf(0f) }
    LaunchedEffect(request.id) {
        delay(4500)
        model.dismissRequestToast()
    }
    Column(
        modifier
            .statusBarsPadding()
            .padding(top = 8.dp, start = 14.dp, end = 14.dp)
            .offset { IntOffset(0, drag.roundToInt()) }
            .fillMaxWidth()
            .clip(WpGroupShape)
            .background(Wp.Raised)
            .pointerInput(request.id) {
                detectVerticalDragGestures(
                    onVerticalDrag = { change, amount ->
                        change.consume()
                        drag += amount
                    },
                    onDragEnd = {
                        if (drag > 36f) model.dismissRequestToast() else drag = 0f
                    },
                )
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        WpText(requestLabel(request), WpType.Sub, Wp.Label, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(8.dp))
        Row {
            Box(
                Modifier
                    .heightIn(min = 36.dp)
                    .clickableNoRipple { model.resolve(request.id, true) }
                    .padding(end = 22.dp),
                contentAlignment = Alignment.Center,
            ) {
                WpText("Accept", WpType.SubMedium, Wp.Accent)
            }
            Box(
                Modifier
                    .heightIn(min = 36.dp)
                    .clickableNoRipple { model.dismissRequestToast() },
                contentAlignment = Alignment.Center,
            ) {
                WpText("Dismiss", WpType.SubMedium, Wp.Red)
            }
        }
    }
}

/** Quiet graphite banner for transient model messages. */@Composable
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
