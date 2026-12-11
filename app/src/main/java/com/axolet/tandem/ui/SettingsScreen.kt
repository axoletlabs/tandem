package com.axolet.tandem.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.axolet.tandem.BuildConfig
import com.axolet.tandem.data.StorageAudit
import com.axolet.tandem.data.StorageBucket
import com.axolet.tandem.images.ImageDiagnostics
import com.axolet.tandem.update.UpdatePhase
import com.axolet.tandem.update.UpdateState

private enum class SettingsPage(val title: String, val icon: ImageVector) {
    PLAYBACK("Playback engine", WpIcons.Play),
    ROOMS("Watch together", WpIcons.Together),
    APPEARANCE("Layout", WpIcons.Aspect),
    SOFTWARE_UPDATE("Software update", WpIcons.Download),
}

@Composable
fun SettingsScreen(model: TandemModel, state: UiState) {
    var page by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    var storageOpen by rememberSaveable { mutableStateOf(false) }
    var aboutOpen by rememberSaveable { mutableStateOf(false) }
    var changelogOpen by rememberSaveable { mutableStateOf(false) }
    val indexScroll = rememberLazyListState()
    val pageScroll = SettingsPage.entries.associateWith { key(it) { rememberLazyListState() } }
    val layout = LocalTandemLayout.current
    val focus = LocalFocusManager.current
    val onNavigate: (SettingsPage?) -> Unit = {
        focus.clearFocus()
        page = it
    }
    LaunchedEffect(Unit) {
        model.refreshStorage()
        model.checkForUpdates()
    }

    BoxWithConstraints(
        Modifier.fillMaxSize().statusBarsPadding().imePadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        val split = layout.wide && maxWidth >= 760.dp
        val indexWidth = minOf(340.dp, maxWidth * 0.39f)
        val visiblePage = page ?: SettingsPage.PLAYBACK.takeIf { split }
        val onBack = { onNavigate(null) }
        BackHandler(!split && page != null) { onBack() }

        // A window resize switches presentation without replaying a navigation transition.
        key(split) {
            Row(Modifier.widthIn(max = if (split) 1070.dp else 620.dp).fillMaxSize()) {
                if (split) {
                    SettingsIndex(
                        model,
                        state,
                        selected = visiblePage,
                        onOpen = onNavigate,
                        onStorage = { storageOpen = true },
                        onAbout = { aboutOpen = true },
                        scrollState = indexScroll,
                        modifier = Modifier.width(indexWidth),
                    )
                }
                SettingsNavigation(visiblePage, split, Modifier.weight(1f)) { currentPage ->
                    if (currentPage == null) {
                        SettingsIndex(
                            model,
                            state,
                            selected = null,
                            onOpen = onNavigate,
                            onStorage = { storageOpen = true },
                            onAbout = { aboutOpen = true },
                            scrollState = indexScroll,
                            modifier = Modifier,
                        )
                    } else {
                        SettingsPageContent(
                            page = currentPage,
                            model = model,
                            state = state,
                            onBack = if (split) null else onBack,
                            scrollState = pageScroll.getValue(currentPage),
                            onOpenChangelog = { changelogOpen = true },
                        )
                    }
                }
            }
        }
    }
    if (storageOpen) StorageSheet(model, state, onDismiss = { storageOpen = false })
    if (aboutOpen) AboutSheet(onDismiss = { aboutOpen = false })
    if (changelogOpen) ChangelogSheet(onDismiss = { changelogOpen = false })
}

@Composable
private fun SettingsNavigation(
    page: SettingsPage?,
    split: Boolean,
    modifier: Modifier,
    content: @Composable (SettingsPage?) -> Unit,
) {
    val end = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
    AnimatedContent(
        targetState = page,
        modifier = modifier.fillMaxSize().clipToBounds(),
        transitionSpec = {
            when {
                split -> fadeIn(tween(190)) togetherWith fadeOut(tween(190))
                targetState == null -> {
                    val motion = tween<IntOffset>(240, easing = FastOutSlowInEasing)
                    (slideInHorizontally(motion) { -end * it / 5 } togetherWith
                        slideOutHorizontally(motion) { end * it }).apply { targetContentZIndex = -1f }
                }
                else -> {
                    val motion = tween<IntOffset>(280, easing = FastOutSlowInEasing)
                    (slideInHorizontally(motion) { end * it } togetherWith
                        slideOutHorizontally(motion) { -end * it / 5 }).apply { targetContentZIndex = 1f }
                }
            }
        },
        label = "Settings navigation",
    ) { currentPage ->
        // Keep the outgoing page visible for motion, with interaction on the destination.
        val interaction = if (currentPage == page) Modifier else Modifier
            .semantics { hideFromAccessibility() }
            .focusProperties { canFocus = false }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                    }
                }
            }
        Box(
            Modifier.fillMaxSize()
                .then(if (split) Modifier else Modifier.background(Wp.Canvas))
                .then(interaction),
        ) { content(currentPage) }
    }
}

@Composable
private fun SettingsIndex(
    model: TandemModel,
    state: UiState,
    selected: SettingsPage?,
    onOpen: (SettingsPage) -> Unit,
    onStorage: () -> Unit,
    onAbout: () -> Unit,
    scrollState: LazyListState,
    modifier: Modifier,
) {
    val settings = state.settings
    val enabledAddons = state.addons.count { it.enabled }
    val compact = LocalTandemLayout.current.short
    LazyColumn(
        modifier.fillMaxSize(),
        state = scrollState,
        contentPadding = rememberTabBarPadding(),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item(key = "title") { SettingsHeading("Settings", compact) }

        item(key = "stremio-library") {
            val account = state.account
            val status = when {
                account == null -> "Library and watched progress"
                state.sync.busy -> "Syncing…"
                state.sync.at > 0 -> "Synced ${relativeTime(state.sync.at)}"
                else -> "Stremio account"
            }
            InsetGroup(header = "Stremio & library") {
                SettingsLink(
                    if (account == null) "Sign in to Stremio" else account.displayName,
                    WpIcons.Person,
                    description = status,
                    onClick = { model.showAccount(true) },
                )
                GroupDivider(indent = 58.dp)
                SettingsLink(
                    "Library",
                    WpIcons.Bookmark,
                    value = if (settings.librarySource == LibrarySource.STREMIO) "Stremio" else "On device",
                    onClick = model::openLibrary,
                )
            }
        }

        item(key = "watching") {
            InsetGroup(header = "Watching") {
                SettingsLink(
                    SettingsPage.PLAYBACK.title,
                    SettingsPage.PLAYBACK.icon,
                    active = selected == SettingsPage.PLAYBACK,
                    onClick = { onOpen(SettingsPage.PLAYBACK) },
                )
                GroupDivider(indent = 58.dp)
                SettingsLink(
                    "Subtitle appearance",
                    WpIcons.Subtitles,
                    onClick = { model.showSubtitleSettings(true) },
                )
                GroupDivider(indent = 58.dp)
                SettingsLink(
                    SettingsPage.ROOMS.title,
                    SettingsPage.ROOMS.icon,
                    active = selected == SettingsPage.ROOMS,
                    onClick = { onOpen(SettingsPage.ROOMS) },
                )
            }
        }

        item(key = "browsing") {
            InsetGroup(header = "Browsing") {
                SettingsLink(
                    "Addons",
                    WpIcons.Layers,
                    value = if (state.addons.isEmpty()) null else "$enabledAddons enabled",
                    onClick = { model.showAddons(true) },
                )
            }
        }

        item(key = "app") {
            InsetGroup(header = "App & device") {
                SettingsLink(
                    SettingsPage.APPEARANCE.title,
                    SettingsPage.APPEARANCE.icon,
                    value = settings.layoutMode.label,
                    active = selected == SettingsPage.APPEARANCE,
                    onClick = { onOpen(SettingsPage.APPEARANCE) },
                )
                GroupDivider(indent = 58.dp)
                SettingsLink(
                    "Storage",
                    WpIcons.Cloud,
                    value = if (state.storage.isEmpty()) null else StorageAudit.format(state.storageTotal),
                    onClick = onStorage,
                )
                GroupDivider(indent = 58.dp)
                SettingsLink(
                    SettingsPage.SOFTWARE_UPDATE.title,
                    SettingsPage.SOFTWARE_UPDATE.icon,
                    value = if (state.update.phase == UpdatePhase.AVAILABLE) "Available" else null,
                    active = selected == SettingsPage.SOFTWARE_UPDATE,
                    onClick = { onOpen(SettingsPage.SOFTWARE_UPDATE) },
                )
                GroupDivider(indent = 58.dp)
                SettingsLink("About Tandem", WpIcons.Info, onClick = onAbout)
            }
        }

        item(key = "affiliation") {
            WpText(
                "Tandem is not affiliated with, endorsed or sponsored by Stremio. " +
                    "Stremio is a trademark of its respective owner.",
                WpType.Micro,
                Wp.SecondaryLabel,
                Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun SettingsHeading(title: String, compact: Boolean, onBack: (() -> Unit)? = null) {
    if (onBack == null) {
        WpText(
            title,
            if (compact) WpType.RailTitle else WpType.LargeTitle,
            Wp.Label,
            Modifier.padding(start = WpMetrics.ScreenMargin, top = 10.dp, end = WpMetrics.ScreenMargin)
                .semantics { heading() },
        )
    } else {
        val backIcon = if (LocalLayoutDirection.current == LayoutDirection.Ltr) WpIcons.ChevronLeft else WpIcons.ChevronRight
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, top = 6.dp, end = WpMetrics.ScreenMargin),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButtonPlain(backIcon, "Back to Settings", Wp.Accent, onBack, size = WpMetrics.MinTouch, glyph = 20.dp)
            WpText(title, WpType.RailTitle, Wp.Label, Modifier.weight(1f).semantics { heading() })
        }
    }
}

@Composable
private fun SettingsLink(
    title: String,
    icon: ImageVector,
    description: String? = null,
    value: String? = null,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    GroupRow(
        onClick = onClick,
        modifier = if (active) Modifier.background(Wp.Accent.copy(alpha = 0.10f)).semantics { selected = true } else Modifier,
    ) {
        Box(
            Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(Wp.Accent.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = Wp.Accent, modifier = Modifier.size(17.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            WpText(title, WpType.Body, Wp.Label)
            if (description != null) WpText(description, WpType.Micro, Wp.SecondaryLabel)
        }
        if (value != null) {
            Spacer(Modifier.width(6.dp))
            WpText(value, WpType.Micro, Wp.SecondaryLabel, Modifier.widthIn(max = 84.dp),
                textAlign = TextAlign.End, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(5.dp))
        val chevron = if (LocalLayoutDirection.current == LayoutDirection.Ltr) WpIcons.ChevronRight else WpIcons.ChevronLeft
        Icon(chevron, contentDescription = null, tint = Wp.Tertiary, modifier = Modifier.size(14.dp))
    }
}

@Composable
private fun SettingsPageContent(
    page: SettingsPage,
    model: TandemModel,
    state: UiState,
    onBack: (() -> Unit)?,
    scrollState: LazyListState,
    onOpenChangelog: () -> Unit,
) {
    val compact = LocalTandemLayout.current.short
    Column(Modifier.fillMaxSize()) {
        SettingsHeading(page.title, compact, onBack)
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            state = scrollState,
            contentPadding = PaddingValues(top = 14.dp, bottom = rememberTabBarPadding().calculateBottomPadding()),
        ) {
            when (page) {
                SettingsPage.APPEARANCE -> {
                    item(key = "layout") {
                        InsetGroup(footer = "Applies to Tandem on this device.") {
                            LayoutMode.entries.forEachIndexed { index, mode ->
                                if (index > 0) GroupDivider()
                                val description = when (mode) {
                                    LayoutMode.AUTO -> "Adapts to the available space."
                                    LayoutMode.PHONE -> "Bottom tabs and a single column."
                                    LayoutMode.TABLET -> "Sidebar navigation and wider shelves."
                                }
                                RadioRow(mode.label, description, state.settings.layoutMode == mode) {
                                    model.setLayoutMode(mode)
                                }
                            }
                        }
                    }
                }
                SettingsPage.PLAYBACK -> item(key = "engine") { PlaybackEngineSettings(model, state) }
                SettingsPage.ROOMS -> item(key = "connection") { RoomSettings(model, state.settings) }
                SettingsPage.SOFTWARE_UPDATE -> item(key = "update") {
                    InsetGroup {
                        GroupRow {
                            WpText("Version", WpType.Body, Wp.Label, Modifier.weight(1f))
                            WpText(BuildConfig.VERSION_NAME, WpType.Body, Wp.SecondaryLabel)
                        }
                        GroupDivider()
                        UpdateRows(model, state)
                        GroupDivider()
                        GroupRow(onClick = onOpenChangelog) {
                            WpText("Release notes", WpType.Body, modifier = Modifier.weight(1f))
                            Icon(WpIcons.ChevronRight, contentDescription = null, tint = Wp.SecondaryLabel, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RoomSettings(model: TandemModel, settings: AppSettings) {
    InsetGroup(
        header = "Hosting",
        footer = if (settings.localRooms) "Guests must be on this Wi-Fi and scan your code."
        else "A room code works from any network through the relay.",
    ) {
        SwitchRow(
            title = "Host on this Wi-Fi",
            checked = settings.localRooms,
            onChange = { model.updateSettings(settings.copy(localRooms = it)) },
        )
        if (!settings.localRooms) {
            GroupDivider()
            GroupRow {
                Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                    WpText("Relay server", WpType.Body)
                    CommitTextField(
                        value = settings.relayUrl,
                        onCommit = { model.updateSettings(settings.copy(relayUrl = it.trim())) },
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                            .semantics { contentDescription = "Relay server address" },
                        placeholder = "wss://…",
                        style = WpType.Sub,
                        keyboardType = KeyboardType.Uri,
                        ellipsize = true,
                    )
                }
            }
        }
    }
}

/**
 * Update controls. Checking happens by opening this screen, so the row states the answer rather
 * than asking for a tap. When a build is actually available the row opens the update popup,
 * which carries the notes, progress and install step; checking, up-to-date and failure stay
 * inline so the list itself still tells you what happened.
 */
@Composable
private fun UpdateRows(model: TandemModel, state: UiState) {
    val update = state.update
    val updateReady = update.available != null && update.phase in setOf(
        UpdatePhase.AVAILABLE, UpdatePhase.READY, UpdatePhase.DOWNLOADING,
        UpdatePhase.VERIFYING, UpdatePhase.INSTALLING, UpdatePhase.MIGRATION,
    )
    val onRowTap: () -> Unit = if (updateReady) {
        { model.showUpdateSheet(true) }
    } else {
        { model.checkForUpdates() }
    }
    GroupRow(onClick = onRowTap) {
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            WpText(
                when (update.phase) {
                    UpdatePhase.AVAILABLE -> "Update available"
                    UpdatePhase.READY -> "Ready to install"
                    UpdatePhase.DOWNLOADING -> "Downloading"
                    UpdatePhase.VERIFYING -> "Verifying"
                    UpdatePhase.INSTALLING -> "Installing"
                    UpdatePhase.MIGRATION -> "New app version"
                    UpdatePhase.UP_TO_DATE -> "Up to date"
                    UpdatePhase.ERROR -> "Couldn't check"
                    else -> "Check for updates"
                },
                WpType.Body,
                Wp.Accent,
            )
            WpText(
                updateStatus(update),
                WpType.Micro,
                Wp.SecondaryLabel,
                Modifier.padding(top = 1.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        when (update.phase) {
            UpdatePhase.CHECKING, UpdatePhase.VERIFYING -> Spinner(size = 18.dp)
            UpdatePhase.DOWNLOADING -> WpText(
                "${(update.progress * 100).toInt()}%",
                WpType.Sub,
                Wp.SecondaryLabel,
            )
            UpdatePhase.INSTALLING -> WpText("Installing…", WpType.Sub, Wp.SecondaryLabel)
            else -> Unit
        }
    }
    if (update.phase == UpdatePhase.DOWNLOADING || update.phase == UpdatePhase.VERIFYING) {
        GroupDivider()
        GroupRow(onClick = null) {
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                UpdateProgressLine(update.progress)
                WpText(
                    if (update.phase == UpdatePhase.VERIFYING) "Checking the download…" else "${(update.progress * 100).toInt()}% downloaded",
                    WpType.Micro,
                    Wp.SecondaryLabel,
                    Modifier.padding(top = 6.dp),
                )
            }
        }
    }
    update.error?.let { error ->
        GroupDivider()
        GroupRow(onClick = when (update.phase) {
            UpdatePhase.MIGRATION -> model::openUpdatePage
            else -> if (update.available != null) model::downloadUpdate else model::checkForUpdates
        }) {
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                WpText(error, WpType.Sub, Wp.Red, maxLines = 2, overflow = TextOverflow.Ellipsis)
                WpText(
                    if (update.phase == UpdatePhase.MIGRATION) "Open the download page" else "Try again",
                    WpType.SubMedium,
                    Wp.Accent,
                    Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

/** One line under the update row: where the check stands, in plain words. */
private fun updateStatus(update: UpdateState): String = when (update.phase) {
    UpdatePhase.IDLE -> "Tandem checks when this screen opens."
    UpdatePhase.CHECKING -> "Contacting tandem.axolet.com…"
    UpdatePhase.UP_TO_DATE -> "Tandem ${BuildConfig.VERSION_NAME} is the newest build."
    UpdatePhase.AVAILABLE -> "Tandem ${update.available?.versionName.orEmpty()} is ready to download."
    UpdatePhase.READY -> "Tandem ${update.available?.versionName.orEmpty()} is downloaded."
    UpdatePhase.DOWNLOADING -> "Tandem ${update.available?.versionName.orEmpty()} is downloading."
    UpdatePhase.VERIFYING -> "Checking the download…"
    UpdatePhase.INSTALLING -> "Finish in the Android installer."
    UpdatePhase.MIGRATION -> "Android can't upgrade this one in place. Open for the download page."
    UpdatePhase.ERROR -> "Tap to try again."
}

@Composable
private fun StorageSheet(model: TandemModel, state: UiState, onDismiss: () -> Unit) {
    LaunchedEffect(state.update.phase, state.playback.visible) { model.refreshStorage() }
    WpSheet(onDismiss = onDismiss) { sheet ->
        SheetTitleRow("Storage", onDismiss = sheet::close)
        SheetScrollBody {
            val buckets = state.storage
            if (buckets.isEmpty()) {
                WpText(
                    "Measuring…",
                    WpType.Sub,
                    Wp.SecondaryLabel,
                    Modifier.padding(horizontal = WpMetrics.GroupTextInset, vertical = 8.dp),
                )
            } else {
                StorageSummary(state.storageTotal, state.storageFree, buckets)
                InsetGroup(
                    header = "Temporary files",
                    footer = "Artwork and catalogs come back when they are needed. " +
                        "Clearing never removes a download or where you left off. Stremio manages its own cache.",
                ) {
                    buckets.forEachIndexed { index, bucket ->
                        if (index > 0) GroupDivider()
                        StorageBucketRow(
                            bucket,
                            canClear = !state.storageClearing && bucket.clearableBytes > 0,
                            onClear = { model.clearStorage(bucket.id) },
                        )
                    }
                }
                val clearable = buckets.sumOf { it.clearableBytes }
                if (clearable > 0 || state.storageClearing) {
                    Spacer(Modifier.height(12.dp))
                    InsetGroup {
                        GroupRow(
                            onClick = if (state.storageClearing) null else ({ model.clearStorage(StorageAudit.ALL) }),
                        ) {
                            Icon(
                                WpIcons.Trash,
                                contentDescription = null,
                                tint = if (state.storageClearing) Wp.SecondaryLabel else Wp.Accent,
                                modifier = Modifier.size(19.dp),
                            )
                            Spacer(Modifier.width(12.dp))
                            WpText(
                                if (state.storageClearing) "Clearing…" else "Clear unused files",
                                WpType.Body,
                                if (state.storageClearing) Wp.SecondaryLabel else Wp.Accent,
                                Modifier.weight(1f),
                            )
                            WpText(
                                StorageAudit.format(clearable),
                                WpType.Sub.copy(fontFeatureSettings = "tnum"),
                                Wp.SecondaryLabel,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            ArtworkLoadingStatus()
            Spacer(Modifier.navigationBarsPadding().height(16.dp))
        }
    }
}

/** The one number that matters, what it is made of, and how much room is left around it. */
@Composable
private fun StorageSummary(total: Long, free: Long, buckets: List<StorageBucket>) {
    Column(
        Modifier
            .padding(horizontal = WpMetrics.GroupTextInset)
            .padding(top = 2.dp, bottom = 18.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                WpText(
                    StorageAudit.format(total),
                    WpType.LargeTitle.copy(fontSize = 30.sp, lineHeight = 34.sp, fontFeatureSettings = "tnum"),
                    Wp.Label,
                )
                WpText(
                    "In temporary files",
                    WpType.Sub,
                    Wp.SecondaryLabel,
                    Modifier.padding(top = 3.dp),
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                WpText(
                    StorageAudit.format(free),
                    WpType.Sub.copy(fontFeatureSettings = "tnum"),
                    Wp.Label,
                )
                WpText("Free", WpType.Micro, Wp.SecondaryLabel, Modifier.padding(top = 2.dp))
            }
        }
        if (total > 0) {
            Spacer(Modifier.height(14.dp))
            StorageBar(buckets, total)
        }
    }
}

/** A hairline breakdown: one rounded segment per cache, largest first. */
@Composable
private fun StorageBar(buckets: List<StorageBucket>, total: Long) {
    // The accent marks the biggest cache; the rest step down through the graphite scale.
    val shades = listOf(Wp.Accent, Color(0xFF636366), Color(0xFF48484A), Color(0xFF3A3A3C), Color(0xFF2C2C2E))
    Canvas(Modifier.fillMaxWidth().height(8.dp)) {
        val gap = 3.dp.toPx()
        val radiusPx = size.height / 2f
        val radius = CornerRadius(radiusPx)
        val ordered = buckets.filter { it.bytes > 0 }.sortedByDescending { it.bytes }
        var x = 0f
        ordered.forEachIndexed { index, bucket ->
            val remaining = size.width - x
            if (remaining <= radiusPx) return@Canvas
            val width = (size.width * (bucket.bytes.toFloat() / total))
                .coerceAtLeast(radiusPx * 2f)
                .coerceAtMost(remaining)
            drawRoundRect(
                color = shades[index % shades.size],
                topLeft = Offset(x, 0f),
                size = Size(width, size.height),
                cornerRadius = radius,
            )
            x += width + gap
        }
    }
}

/**
 * Name on the left, size in a fixed column, Clear in a fixed slot.
 * The slot stays when there is nothing to clear, so a 0 B row cannot shift the figures.
 */
@Composable
private fun StorageBucketRow(bucket: StorageBucket, canClear: Boolean, onClear: () -> Unit) {
    GroupRow(onClick = null) {
        Box(
            Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(Wp.Tertiary.copy(alpha = 0.55f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                when (bucket.id) {
                    StorageAudit.ENGINE -> WpIcons.Play
                    StorageAudit.IMAGES -> WpIcons.Photo
                    StorageAudit.CATALOGS -> WpIcons.Layers
                    StorageAudit.HTTP -> WpIcons.Globe
                    else -> WpIcons.Download
                },
                contentDescription = null,
                tint = Wp.SecondaryLabel,
                modifier = Modifier.size(16.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).padding(vertical = 9.dp)) {
            WpText(bucket.label, WpType.Body, Wp.Label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (bucket.detail.isNotBlank()) {
                WpText(
                    bucket.detail,
                    WpType.Micro,
                    Wp.SecondaryLabel,
                    Modifier.padding(top = 1.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        WpText(
            StorageAudit.format(bucket.bytes),
            WpType.Sub.copy(fontFeatureSettings = "tnum"),
            Wp.SecondaryLabel,
            Modifier.width(66.dp),
            maxLines = 1,
            overflow = TextOverflow.Clip,
            textAlign = TextAlign.End,
        )
        Box(
            Modifier
                .padding(start = 6.dp)
                .width(66.dp)
                // The pill is small; the target is the full row height.
                .heightIn(min = WpMetrics.MinTouch)
                .then(
                    if (canClear) {
                        Modifier
                            .clickableNoRipple(onClear)
                            .semantics { contentDescription = "Clear ${bucket.label}" }
                    } else Modifier,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (canClear) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(17.dp))
                        .background(Wp.Tertiary.copy(alpha = 0.6f))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    WpText("Clear", WpType.Caption, Wp.Accent)
                }
            }
        }
    }
}

/** Poster pipeline health, so a blank grid can be diagnosed on the phone itself. */
@Composable
private fun ArtworkLoadingStatus() {
    val diagnostics by ImageDiagnostics.state.collectAsState()
    val failure = diagnostics.lastFailure
    Column(Modifier.fillMaxWidth().padding(horizontal = WpMetrics.GroupTextInset)) {
        WpText("Artwork loading", WpType.SubMedium, Wp.Label, Modifier.semantics { heading() })
        WpText(
            diagnostics.summary ?: "No posters loaded yet",
            WpType.Sub,
            if (diagnostics.loaded == 0 && diagnostics.failed > 0) Wp.Red else Wp.SecondaryLabel,
            Modifier.padding(top = 3.dp),
        )
        if (failure != null && failure.host != "unknown") {
            WpText(
                "Last failure on ${failure.host} · ${failure.reason}",
                WpType.Micro,
                Wp.SecondaryLabel,
                Modifier.padding(top = 3.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PlaybackEngineSettings(model: TandemModel, state: UiState) {
    val settings = state.settings
    val preset = settings.enginePreset
    val custom = preset == EnginePreset.CUSTOM
    val needsAddress = custom && settings.stremioUrl.isBlank()
    var address by remember(settings.stremioUrl, preset) { mutableStateOf(settings.stremioUrl) }
    val editing = custom && address.trim() != settings.stremioUrl
    val focus = LocalFocusManager.current
    val applyAddress: () -> Unit = {
        focus.clearFocus()
        model.updateSettings(settings.copy(stremioUrl = address.trim()))
    }

    InsetGroup {
        RadioRow("Built-in engine", "Streams directly in Tandem.", preset == EnginePreset.BUILT_IN) {
            model.selectEnginePreset(EnginePreset.BUILT_IN)
        }
        GroupDivider()
        RadioRow("Stremio on this phone", "Uses the Stremio app.", preset == EnginePreset.STREMIO_APP) {
            model.selectEnginePreset(EnginePreset.STREMIO_APP)
        }
        GroupDivider()
        RadioRow("Custom server", "Connects to a Stremio server by address.", custom) {
            model.selectEnginePreset(EnginePreset.CUSTOM)
        }
    }
    Spacer(Modifier.height(12.dp))
    InsetGroup(footer = if (!editing && !state.engineChecking) state.engineTestMessage else null) {
        if (custom) {
            GroupRow {
                Column(Modifier.weight(1f).padding(vertical = 9.dp)) {
                    WpText("Server address", WpType.Micro, Wp.SecondaryLabel)
                    PlainTextField(
                        value = address,
                        onValueChange = { address = it },
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                            .semantics { contentDescription = "Server address" },
                        placeholder = "http://192.168.1.10:11470",
                        keyboardType = KeyboardType.Uri,
                        keyboardActions = KeyboardActions(onDone = { if (editing) applyAddress() }),
                        style = WpType.Sub,
                    )
                }
            }
            GroupDivider()
        }
        val status = when {
            editing -> "Unsaved address"
            needsAddress -> "Enter a server address"
            state.engineChecking -> "Checking…"
            state.engineAvailable == true -> "Engine ready"
            state.engineAvailable == false -> "Unavailable"
            else -> "Not checked"
        }
        GroupRow(
            onClick = when {
                editing -> applyAddress
                needsAddress || state.engineChecking || !state.settingsLoaded -> null
                else -> model::probeEngine
            },
        ) {
            if (state.engineChecking && !editing) {
                Spinner(size = 14.dp)
                Spacer(Modifier.width(8.dp))
            }
            WpText(
                status,
                WpType.SubMedium,
                when {
                    editing -> Wp.SecondaryLabel
                    state.engineAvailable == true -> Wp.Label
                    state.engineAvailable == false -> Wp.Red
                    else -> Wp.SecondaryLabel
                },
                Modifier.weight(1f),
            )
            if (editing || (!state.engineChecking && !needsAddress)) {
                Spacer(Modifier.width(10.dp))
                WpText(
                    if (editing) "Save & check" else "Check",
                    WpType.SubMedium,
                    Wp.Accent,
                )
            }
        }
        if (preset == EnginePreset.STREMIO_APP && state.engineAvailable != true) {
            GroupDivider()
            GroupRow(onClick = model::openStremio) {
                WpText("Open Stremio", WpType.Body, Wp.Accent, Modifier.weight(1f))
                Icon(WpIcons.ArrowUpRight, contentDescription = null, tint = Wp.SecondaryLabel, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun UpdateProgressLine(progress: Float) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(3.dp)
            .clip(WpGroupShape)
            .background(Wp.Tertiary),
    ) {
        Box(
            Modifier
                .fillMaxWidth(progress.coerceIn(0.02f, 1f))
                .height(3.dp)
                .clip(WpGroupShape)
                .background(Wp.Accent),
        )
    }
}
