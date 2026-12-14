package com.axolet.tandem.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.axolet.tandem.LocalInPictureInPicture
import com.axolet.tandem.R
import com.axolet.tandem.data.MediaItem
import com.axolet.tandem.sync.GUEST_REQUEST_TIMEOUT_MS
import com.axolet.tandem.sync.GuestRequest
import com.axolet.tandem.update.UpdatePhase
import kotlinx.coroutines.delay

/**
 * Root shell owned by [TandemModel]: tab content, detail and player overlays, sheets, and
 * transient messages. There is no mini-player: leaving the player ends that playback, and a
 * playing film either owns the screen or lives in PiP.
 */
@Composable
fun TandemApp(model: TandemModel) {
    val state by model.state.collectAsStateWithLifecycle()
    CompositionLocalProvider(LocalTandemLayout provides currentTandemLayout(state.settings.layoutMode)) {
        TandemContent(model, state)
    }
}

internal val UiState.detailOpen: Boolean get() = detail != null || loadingDetail

@Composable
private fun TandemContent(model: TandemModel, state: UiState) {
    val layout = LocalTandemLayout.current
    val inPip = LocalInPictureInPicture.current
    val focusManager = LocalFocusManager.current
    val tvBridge = remember { TvFocusBridge() }
    val requestTvFocus = rememberTvFocusRequester()
    // Focus safety net: if a screen change ever leaves nothing focused, the next D-pad press
    // puts the ring back on the current screen instead of moving blind.
    var rootHasFocus by remember { mutableStateOf(false) }
    var railFocusCount by remember { mutableIntStateOf(0) }
    val tvFocusFallback = remember { mutableStateOf<(() -> Boolean)?>(null) }
    val tvInputTick = remember { mutableIntStateOf(0) }
    val restoreTvFocus: () -> Boolean = {
        tvFocusFallback.value?.invoke()?.takeIf { it }
            ?: (tvBridge.contentFocus.safeRequestFocus() || tvBridge.railFocus.safeRequestFocus())
    }
    LaunchedEffect(state.detail?.id, state.tab, state.playback.visible, layout.tv) {
        if (!layout.tv) focusManager.clearFocus()
    }

    // Hoisted so switching tabs does not throw the feed's scroll position away with the subtree.
    val discoverList = androidx.compose.runtime.saveable.rememberSaveable(
        saver = androidx.compose.foundation.lazy.LazyListState.Saver,
    ) { androidx.compose.foundation.lazy.LazyListState() }
    val discoverMenuLayer = rememberGraphicsLayer()
    val discoverMenu = remember(discoverMenuLayer) { DiscoverPosterMenuState(discoverMenuLayer) }
    LaunchedEffect(layout) { discoverMenu.active = null }
    val playerFullscreen = state.playback.visible
    val detailVisible = state.detailOpen && !playerFullscreen
    val anyModalOpen = state.sourceSheet || state.roomSheet || state.accountSheet ||
        state.addonSheet || state.subtitleSheet || state.updateSheet || (!layout.tv && state.libraryOpen)
    LaunchedEffect(state.tab, detailVisible, playerFullscreen, inPip) {
        if (state.tab != AppTab.DISCOVER || detailVisible || playerFullscreen || inPip) {
            discoverMenu.active = null
        }
    }
    LaunchedEffect(layout.tv, state.tab, state.libraryOpen, detailVisible, playerFullscreen, anyModalOpen) {
        if (layout.tv && !detailVisible && !playerFullscreen && !anyModalOpen) {
            if (!requestTvFocus(tvBridge.contentFocus)) requestTvFocus(tvBridge.railFocus)
        }
    }
    CompositionLocalProvider(
        LocalTvFocusBridge provides tvBridge.takeIf { layout.tv },
        LocalTvFocusFallback provides tvFocusFallback.takeIf { layout.tv },
        LocalTvInputTick provides tvInputTick,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .onFocusChanged { rootHasFocus = it.hasFocus }
                .onPreviewKeyEvent { event ->
                    if (layout.tv && event.type == KeyEventType.KeyDown) tvInputTick.intValue++
                    false
                }
                .onKeyEvent { event ->
                    if (TV_FOCUS_LOG && layout.tv && event.key in TvDirectionKeys) {
                        android.util.Log.d(TV_FOCUS_TAG, "root sees unconsumed ${event.key} ${event.type} rootHasFocus=$rootHasFocus")
                    }
                    val tvDpad = layout.tv && !rootHasFocus && event.type == KeyEventType.KeyDown &&
                        event.key in TvDirectionKeys
                    if (tvDpad) {
                        // Key presses only reach this handler once the window has focus and its
                        // first focus pass is history, so a direct request is safe here.
                        if (TV_FOCUS_LOG) android.util.Log.d(TV_FOCUS_TAG, "safety net fired on ${event.key}")
                        restoreTvFocus()
                        true
                    } else {
                        false
                    }
                }
                .background(Wp.Canvas),
        ) {
            if (!layout.tv || (!detailVisible && !playerFullscreen)) {
                Box(Modifier.fillMaxSize().safeHorizontalPadding(), contentAlignment = Alignment.TopCenter) {
                    Box(Modifier.widthIn(max = layout.phoneContentLimit).fillMaxSize()) {
                        Box(Modifier.fillMaxSize().padding(start = if (inPip) 0.dp else layout.railWidth).clipToBounds()) {
                            if (layout.tv && state.libraryOpen) {
                                TvLibraryScreen(model, state)
                            } else {
                                when (state.tab) {
                                    AppTab.DISCOVER -> DiscoverScreen(
                                        model,
                                        DiscoverFeedState(
                                            rails = state.rails,
                                            postersEnabled = !state.detailOpen,
                                            loadingHome = state.loadingHome,
                                            homeError = state.homeError,
                                            library = state.library,
                                            continueWatching = state.continueWatching,
                                            continueDetailsOnTap = state.continueDetailsOnTap,
                                            watched = state.watched,
                                            inProgressIds = state.inProgressIds,
                                            settingsLoaded = state.settingsLoaded,
                                        ),
                                        discoverList,
                                        discoverMenu,
                                    )
                                    AppTab.SEARCH -> SearchScreen(model, state)
                                    AppTab.PARTY -> TogetherScreen(model, state)
                                    AppTab.SETTINGS -> SettingsScreen(model, state)
                                }
                            }
                        }
                        if (!inPip) {
                            val alignment = if (layout.wide) Alignment.TopStart else Alignment.BottomCenter
                            TabBar(
                                model,
                                state.tab,
                                state.libraryOpen,
                                Modifier.align(alignment),
                                onRailFocus = { focused -> railFocusCount += if (focused) 1 else -1 },
                            )
                        }
                    }
                }
            }

            var playerSheet by rememberSaveable(playerFullscreen) { mutableStateOf<PlayerSheet?>(null) }
            var lastDetail by remember { mutableStateOf<MediaItem?>(null) }
            state.detail?.let { lastDetail = it }
            // Register screen Back before any in-window sheet or menu so an open overlay gets it first.
            BackHandler(
                enabled = layout.tv && !inPip && !detailVisible && !playerFullscreen && !anyModalOpen &&
                    !state.libraryOpen && state.tab == AppTab.DISCOVER && railFocusCount == 0,
            ) {
                tvBridge.railFocus.safeRequestFocus()
            }
            BackHandler(
                enabled = !inPip && !state.sourceSheet && !state.roomSheet &&
                    (detailVisible || (playerFullscreen && !layout.tv && playerSheet == null)),
            ) {
                if (playerFullscreen) model.minimizePlayer() else model.closeDetail()
            }
            BackHandler(
                enabled = layout.tv && !inPip && !detailVisible && !playerFullscreen && !anyModalOpen &&
                    (state.libraryOpen || state.tab != AppTab.DISCOVER),
            ) {
                if (state.libraryOpen) {
                    model.closeLibrary()
                } else {
                    model.selectTab(AppTab.DISCOVER)
                }
            }

            key(state.tab, state.libraryOpen) {
                AnimatedVisibility(
                    visible = detailVisible,
                    modifier = if (layout.expanded && !layout.tv) {
                        Modifier.safeHorizontalPadding().padding(start = layout.railWidth).clipToBounds()
                    } else {
                        Modifier
                    },
                    enter = if (layout.tv) fadeIn(tween(150)) else slideInHorizontally(tween(300, easing = FastOutSlowInEasing)) { it },
                    exit = if (layout.tv) fadeOut(tween(120)) else slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { it },
                ) {
                    DetailScreen(model, state, state.detail ?: lastDetail)
                }
            }

            AnimatedVisibility(
                visible = playerFullscreen,
                enter = if (layout.tv) fadeIn(tween(140)) else slideInVertically(tween(300, easing = FastOutSlowInEasing)) { it } +
                    fadeIn(tween(160)),
                exit = if (layout.tv) fadeOut(tween(140)) else slideOutVertically(tween(260, easing = FastOutSlowInEasing)) { it } +
                    fadeOut(tween(180)),
            ) {
                PlayerScreen(model, state, playerSheet, onSheet = { playerSheet = it })
            }

            // Screen-level sheets share the same chrome and scrim from any tab.
            if (!inPip) {
                SourceSheet(model, state)
                RoomSheet(model, state)
                if (state.libraryOpen && !layout.tv) LibrarySheet(model, state, onDismiss = model::closeLibrary)
                if (state.accountSheet) AccountSheet(model, state, onDismiss = { model.showAccount(false) })
                if (state.addonSheet) AddonsSheet(model, state, onDismiss = { model.showAddons(false) })
                if (state.subtitleSheet && !playerFullscreen) SubtitleAppearanceSheet(
                    style = state.settings.subtitles,
                    onChange = model::updateSubtitleStyle,
                    onDismiss = { model.showSubtitleSettings(false) },
                )
                if (state.updateSheet) UpdateSheet(
                    model = model,
                    state = state,
                    onDismiss = { model.showUpdateSheet(false) },
                )
            }

            if (!inPip) ToastOverlay(
                message = state.message,
                onTimeout = model::clearMessage,
                modifier = Modifier.align(Alignment.TopCenter),
            )

            if (!inPip) RequestToast(
                model,
                state.requestToast,
                Modifier.align(if (layout.tv) Alignment.TopEnd else Alignment.TopCenter),
            )

            // One quiet line on Home that a newer build exists. It never blocks, leaves on its own,
            // and a tap opens the update popup directly, notes and all.
            if (!inPip) UpdateNotice(
                state = state,
                onOpen = { model.showUpdateSheet(true) },
                modifier = Modifier.align(Alignment.TopCenter),
            )

            if (!state.detailOpen && !layout.tv) discoverMenu.active?.let { selection ->
                DiscoverPosterMenu(selection, discoverMenu.layer, onDismiss = { discoverMenu.active = null })
            }
        }
    }
}

/** The four destinations share their actions and semantics across both placements; TV adds Library. */
@Composable
private fun TabBar(
    model: TandemModel,
    selected: AppTab,
    libraryOpen: Boolean,
    modifier: Modifier,
    onRailFocus: (Boolean) -> Unit = {},
) {
    val layout = LocalTandemLayout.current
    val short = layout.short
    val bridge = LocalTvFocusBridge.current
    var lastSearchTap by remember { mutableLongStateOf(0L) }
    val select: (AppTab) -> Unit = { tab ->
        if (tab == AppTab.SEARCH) {
            val now = android.os.SystemClock.uptimeMillis()
            if (!layout.tv && (selected == tab || now - lastSearchTap < 400L)) model.focusSearch()
            else model.selectTab(tab)
            lastSearchTap = now
        } else {
            model.selectTab(tab)
        }
    }
    val destinations = listOf(
        Triple(AppTab.DISCOVER, "Discover", WpIcons.Discover),
        Triple(AppTab.SEARCH, "Search", WpIcons.Search),
        Triple(AppTab.PARTY, "Together", WpIcons.Together),
        Triple(AppTab.SETTINGS, "Settings", WpIcons.Settings),
    )
    if (layout.tv) {
        Column(
            modifier
                .width(layout.railWidth)
                .padding(start = 24.dp, end = 8.dp, top = layout.overscanVertical, bottom = layout.overscanVertical)
                .verticalScroll(rememberScrollState())
                .selectableGroup(),
            horizontalAlignment = Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.padding(start = 10.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                    Image(
                        painterResource(R.drawable.tandem_foreground),
                        contentDescription = null,
                        modifier = Modifier.requiredSize(52.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                WpText("Tandem", WpType.Title, Wp.Label, maxLines = 1)
            }
            val tvDestinations = listOf(
                Triple("Discover", WpIcons.Discover, !libraryOpen && selected == AppTab.DISCOVER) to { select(AppTab.DISCOVER) },
                Triple("Search", WpIcons.Search, !libraryOpen && selected == AppTab.SEARCH) to { select(AppTab.SEARCH) },
                Triple("Library", WpIcons.Bookmark, libraryOpen) to { model.openLibrary() },
                Triple("Together", WpIcons.Together, !libraryOpen && selected == AppTab.PARTY) to { select(AppTab.PARTY) },
                Triple("Settings", WpIcons.Settings, !libraryOpen && selected == AppTab.SETTINGS) to { select(AppTab.SETTINGS) },
            )
            tvDestinations.forEach { (item, onClick) ->
                val (label, icon, isSelected) = item
                TvRailItem(
                    label = label,
                    icon = icon,
                    isSelected = isSelected,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("tv-rail-${label.lowercase()}")
                        .then(
                            if (isSelected && bridge != null) Modifier.focusRequester(bridge.railFocus)
                            else Modifier,
                        )
                        .tvRightToContent(),
                    onRailFocus = onRailFocus,
                    onClick = onClick,
                )
            }
        }
    } else if (layout.wide) {
        Column(
            modifier
                .width(layout.railWidth)
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 8.dp)
                .selectableGroup(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (short) 4.dp else 8.dp),
        ) {
            // The bare Weave mark. The launcher foreground keeps the mark in the middle 35% of
            // its size, as adaptive icons need, so it is drawn larger than its place in the rail.
            Box(Modifier.size(if (short) 54.dp else 64.dp), contentAlignment = Alignment.Center) {
                Image(
                    painterResource(R.drawable.tandem_foreground),
                    contentDescription = null,
                    modifier = Modifier.requiredSize(if (short) 76.dp else 90.dp),
                )
            }
            destinations.forEach { (tab, label, icon) ->
                TabItem(label, icon, selected == tab, Modifier.fillMaxWidth(), rail = true) {
                    select(tab)
                }
            }
        }
    } else {
        Column(modifier.fillMaxWidth().background(Wp.Canvas).navigationBarsPadding()) {
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(Wp.Separator))
            Row(Modifier.fillMaxWidth().height(49.dp).selectableGroup()) {
                destinations.forEach { (tab, label, icon) ->
                    TabItem(label, icon, selected == tab, Modifier.weight(1f).fillMaxSize()) {
                        select(tab)
                    }
                }
            }
        }
    }
}

@Composable
private fun TvRailItem(
    label: String,
    icon: ImageVector,
    isSelected: Boolean,
    modifier: Modifier = Modifier,
    onRailFocus: (Boolean) -> Unit = {},
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    var focused by remember { mutableStateOf(false) }
    DisposableEffect(focused) {
        if (focused) onRailFocus(true)
        onDispose { if (focused) onRailFocus(false) }
    }
    val iconColor = if (isSelected || focused) Wp.Accent else Wp.SecondaryLabel
    val textColor = if (isSelected || focused) Wp.Label else Wp.SecondaryLabel
    Row(
        modifier = modifier
            .heightIn(min = 52.dp)
            .tvFocus(
                shape = WpButtonShape,
                scale = 1.03f,
                focusedBackground = Wp.Raised,
                onFocusChange = { focused = it },
            )
            .clip(WpButtonShape)
            .background(if (isSelected) Wp.Accent.copy(alpha = 0.16f) else Color.Transparent)
            .selectable(
                selected = isSelected,
                role = Role.Tab,
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = iconColor, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        WpText(
            label,
            WpType.SubMedium,
            textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TabItem(
    label: String,
    icon: ImageVector,
    isSelected: Boolean,
    modifier: Modifier,
    rail: Boolean = false,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = rememberHaptics()
    val color = if (isSelected) Wp.Accent else Wp.SecondaryLabel
    val compactRail = rail && LocalTandemLayout.current.width < 600.dp
    val target = modifier
        .pressScale(pressed)
        .clip(WpButtonShape)
        .selectable(selected = isSelected, role = Role.Tab, interactionSource = interaction, indication = null) {
            haptics.tap()
            onClick()
        }
    Column(
        target.then(
            if (rail) Modifier.heightIn(min = 60.dp)
                .padding(horizontal = if (compactRail) 1.dp else 4.dp, vertical = 4.dp)
            else Modifier,
        ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (rail) {
            Box(
                Modifier.size(width = 48.dp, height = 30.dp).clip(WpButtonShape)
                    .background(if (isSelected) Wp.Accent.copy(alpha = 0.16f) else if (pressed) Wp.Group else Color.Transparent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = label, tint = color, modifier = Modifier.size(22.dp))
            }
        } else {
            Icon(icon, contentDescription = label, tint = color, modifier = Modifier.size(25.dp))
        }
        Spacer(Modifier.height(3.dp))
        WpText(
            label,
            WpType.Caption,
            if (rail && isSelected) Wp.Label else color,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Host nudge for the newest guest ask. Who and what sit on separate lines, and the two answers
 * are real buttons. It drops in from the top, hides itself after a few seconds, and flicks up
 * to leave. Not now only hides the banner. The ask stays in the Together tray.
 */
@Composable
private fun RequestToast(model: TandemModel, request: GuestRequest?, modifier: Modifier = Modifier) {
    val haptics = rememberHaptics()
    // The timer lives here, not inside the animated card. The exiting card stays composed for
    // the leave animation, and its own timer would dismiss whatever ask arrived next.
    LaunchedEffect(request?.id) {
        if (request == null) return@LaunchedEffect
        haptics.confirm()
        // The banner lives exactly as long as the ask can: the request itself is resolved as
        // timed out on the host after the same window, so the nudge and the tray agree.
        val remaining = (request.receivedAt + GUEST_REQUEST_TIMEOUT_MS - System.currentTimeMillis())
            .coerceAtLeast(0L)
        delay(remaining)
        model.dismissRequestToast()
    }
    val tv = LocalTandemLayout.current.tv
    AnimatedContent(
        targetState = request,
        modifier = modifier
            .zIndex(4f)
            .statusBarsPadding()
            .safeHorizontalPadding()
            .padding(
                top = if (tv) 27.dp else 8.dp,
                start = 16.dp,
                end = if (tv) 48.dp else 16.dp,
            )
            .widthIn(max = 440.dp),
        contentAlignment = Alignment.TopCenter,
        contentKey = { it?.id },
        transitionSpec = {
            val ease = FastOutSlowInEasing
            val enter = fadeIn(tween(180)) +
                slideInVertically(tween(280, easing = ease)) { -it } +
                scaleIn(tween(280, easing = ease), initialScale = 0.96f, transformOrigin = TransformOrigin(0.5f, 0f))
            val exit = fadeOut(tween(150)) +
                slideOutVertically(tween(220, easing = ease)) { -it }
            (enter togetherWith exit).using(
                SizeTransform(clip = false) { _, _ -> tween(220, easing = ease) },
            )
        },
        label = "request-toast",
    ) { current ->
        if (current == null) {
            Box(Modifier.fillMaxWidth())
        } else {
            RequestToastCard(model, current)
        }
    }
}

@Composable
private fun RequestToastCard(model: TandemModel, request: GuestRequest) {
    var dragY by remember(request.id) { mutableFloatStateOf(0f) }
    var dragging by remember(request.id) { mutableStateOf(false) }
    var flung by remember(request.id) { mutableStateOf(false) }
    val settled by animateFloatAsState(
        targetValue = if (dragging || flung) dragY else 0f,
        animationSpec = if (dragging) tween(durationMillis = 0) else spring(dampingRatio = 0.78f, stiffness = 480f),
        label = "request-toast-drag",
    )
    val translation = if (dragging || flung) dragY else settled
    // A hairline that drains over the ask's lifetime: the timeout is visible instead of silent.
    val drain = remember(request.id) { Animatable(1f) }
    LaunchedEffect(request.id) {
        val remaining = (request.receivedAt + GUEST_REQUEST_TIMEOUT_MS - System.currentTimeMillis())
            .coerceAtLeast(0L)
        drain.snapTo(1f)
        drain.animateTo(0f, tween(remaining.toInt().coerceAtLeast(1), easing = LinearEasing))
    }
    val tv = LocalTandemLayout.current.tv
    Column(
        Modifier
            .fillMaxWidth()
            .graphicsLayer {
                translationY = translation
                alpha = if (translation < 0f) (1f + translation / 280f).coerceIn(0.35f, 1f) else 1f
            }
            .shadow(
                elevation = 16.dp,
                shape = WpGroupShape,
                clip = false,
                ambientColor = Color(0x73000000),
                spotColor = Color(0xA6000000),
            )
            .clip(WpGroupShape)
            .background(Wp.Raised)
            .border(0.5.dp, Wp.Label.copy(alpha = 0.10f), WpGroupShape)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .then(
                if (tv) Modifier else Modifier.pointerInput(request.id) {
                    detectVerticalDragGestures(
                        onDragStart = { dragging = true },
                        onVerticalDrag = { change, amount ->
                            change.consume()
                            val proposed = if (dragY >= 0f && amount > 0f) dragY + amount * 0.35f else dragY + amount
                            // Up leaves freely. Down resists, so a miss still feels attached to the top.
                            dragY = proposed.coerceIn(-280f, 28f)
                        },
                        onDragEnd = {
                            dragging = false
                            if (dragY < -72f) {
                                flung = true
                                model.dismissRequestToast()
                            } else {
                                dragY = 0f
                            }
                        },
                        onDragCancel = {
                            dragging = false
                            if (!flung) dragY = 0f
                        },
                    )
                },
            ),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(Wp.Accent.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (request.kind == "pause") WpIcons.Pause else WpIcons.Play,
                        contentDescription = null,
                        tint = Wp.Accent,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    WpText(
                        requestWho(request),
                        WpType.Title,
                        Wp.Label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    WpText(
                        requestAsk(request),
                        WpType.Sub,
                        Wp.SecondaryLabel,
                        Modifier.padding(top = 1.dp),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ToastChoice(
                    text = "Not now",
                    container = Color.White.copy(alpha = 0.08f),
                    pressedContainer = Color.White.copy(alpha = 0.16f),
                    confirm = false,
                    onClick = model::dismissRequestToast,
                    modifier = Modifier.weight(1f),
                )
                ToastChoice(
                    text = requestAcceptLabel(request),
                    container = Wp.Accent,
                    pressedContainer = Wp.AccentPressed,
                    confirm = true,
                    onClick = { model.resolve(request.id, true) },
                    modifier = Modifier.weight(1.12f),
                )
            }
        }
        // The timeout rail, only as wide as the time the ask has left.
        Box(Modifier.fillMaxWidth().height(2.dp).background(Color.White.copy(alpha = 0.06f))) {
            Box(
                Modifier
                    .fillMaxWidth(drain.value.coerceIn(0f, 1f))
                    .height(2.dp)
                    .background(Wp.Accent.copy(alpha = 0.85f)),
            )
        }
    }
}

/** Equal banner actions. Filled blue is the thing that happens. Graphite only hides the banner. */
@Composable
private fun ToastChoice(
    text: String,
    container: Color,
    pressedContainer: Color,
    confirm: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = rememberHaptics()
    val tv = LocalTandemLayout.current.tv
    Box(
        modifier
            .pressScale(pressed)
            .height(if (tv) 48.dp else 42.dp)
            .tvFocus(shape = WpButtonShape, scale = 1.03f)
            .clip(WpButtonShape)
            .background(if (pressed) pressedContainer else container)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button) {
                if (confirm) haptics.confirm() else haptics.tap()
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        WpText(text, WpType.SubMedium, if (confirm) Wp.OnAccent else Wp.Label)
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
            .safeHorizontalPadding()
            .padding(top = 10.dp, start = 16.dp, end = 16.dp)
            .widthIn(max = 440.dp),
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

/**
 * A newer build exists. This is a notification, not a card: one line, no buttons, gone after a
 * few seconds. It shows once per build per launch, and only on Home. A tap opens the update
 * popup, which carries the notes, progress and install step.
 */
@Composable
private fun UpdateNotice(state: UiState, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val manifest = state.update.available
    var shownCode by remember { mutableStateOf(0) }
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(manifest?.versionCode, state.tab, state.update.dismissed) {
        // Changing tabs cancels the previous timer, so close its notice before starting again.
        visible = false
        if (manifest == null || state.update.dismissed) return@LaunchedEffect
        if (state.tab != AppTab.DISCOVER) return@LaunchedEffect
        if (shownCode == manifest.versionCode) return@LaunchedEffect
        shownCode = manifest.versionCode
        visible = true
        delay(6_000)
        visible = false
    }
    AnimatedVisibility(
        visible = visible && manifest != null && state.tab == AppTab.DISCOVER,
        modifier = modifier
            .zIndex(2f)
            .statusBarsPadding()
            .safeHorizontalPadding()
            .padding(top = 10.dp, start = 16.dp, end = 16.dp)
            .widthIn(max = 500.dp),
        enter = fadeIn(tween(160)) + slideInVertically(tween(220)) { -it },
        exit = fadeOut(tween(180)) + slideOutVertically(tween(200)) { -it },
    ) {
        Row(
            Modifier
                .clip(WpGroupShape)
                .background(Wp.Raised)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                    visible = false
                    onOpen()
                }
                .padding(start = 14.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(Wp.Accent),
            )
            Spacer(Modifier.width(10.dp))
            WpText(
                if (state.update.phase == UpdatePhase.MIGRATION) "Tandem ${manifest?.versionName.orEmpty()} needs a manual install"
                else "Tandem ${manifest?.versionName.orEmpty()} is available",
                WpType.Sub,
                Wp.Label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(6.dp))
            Icon(
                WpIcons.ChevronRight,
                contentDescription = null,
                tint = Wp.SecondaryLabel,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}
