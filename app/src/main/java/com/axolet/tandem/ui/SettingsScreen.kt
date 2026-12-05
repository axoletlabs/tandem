package com.axolet.tandem.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.axolet.tandem.BuildConfig
import com.axolet.tandem.data.StorageAudit
import com.axolet.tandem.data.StorageBucket
import com.axolet.tandem.images.ImageDiagnostics
import com.axolet.tandem.update.UpdatePhase
import com.axolet.tandem.update.UpdateState

@Composable
fun SettingsScreen(model: TandemModel, state: UiState) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        SettingsContent(model, state, Modifier.widthIn(max = 660.dp))
    }
}

@Composable
private fun SettingsContent(model: TandemModel, state: UiState, modifier: Modifier) {
    val settings = state.settings
    val account = state.account
    var storageOpen by remember { mutableStateOf(false) }
    var aboutOpen by remember { mutableStateOf(false) }
    // Sizes are on disk: measure them off the main thread whenever this screen opens.
    LaunchedEffect(Unit) { model.refreshStorage() }
    // The update check lives here now: opening Settings is the automatic check, and its result
    // is right below. Home only gets a one-line notice.
    LaunchedEffect(Unit) { model.checkForUpdates() }

    LazyColumn(
        modifier
            .fillMaxSize()
            .statusBarsPadding()
            .imePadding(),
        contentPadding = rememberTabBarPadding(),
    ) {
        item {
            LargeTitle("Settings", Modifier.padding(top = 8.dp, bottom = 14.dp))
        }

        item {
            InsetGroup(header = "Stremio account") {
                GroupRow(onClick = { model.showAccount(true) }) {
                    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                        WpText(
                            if (account == null) "Sign in to Stremio" else account.displayName,
                            WpType.Body,
                            if (account == null) Wp.Accent else Wp.Label,
                        )
                        WpText(
                            when {
                                account == null -> "Sign in to use the library already in your Stremio apps."
                                state.sync.busy -> "Syncing…"
                                state.sync.at > 0 -> "Synced ${relativeTime(state.sync.at)}"
                                else -> "Signed in."
                            },
                            WpType.Micro,
                            Wp.SecondaryLabel,
                            Modifier.padding(top = 1.dp),
                        )
                    }
                    Icon(WpIcons.ChevronRight, contentDescription = null, tint = Wp.Tertiary, modifier = Modifier.size(16.dp))
                }
                GroupDivider()
                GroupRow(onClick = model::openLibrary) {
                    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                        WpText("Library", WpType.Body, Wp.Label)
                        WpText(
                            buildString {
                                append(
                                    if (settings.librarySource == LibrarySource.STREMIO) {
                                        "Stremio account"
                                    } else {
                                        "This phone"
                                    },
                                )
                                append(" · ")
                                append(
                                    when (state.library.size) {
                                        0 -> "empty"
                                        1 -> "1 title"
                                        else -> "${state.library.size} titles"
                                    },
                                )
                            },
                            WpType.Micro,
                            Wp.SecondaryLabel,
                            Modifier.padding(top = 1.dp),
                        )
                    }
                    Icon(WpIcons.ChevronRight, contentDescription = null, tint = Wp.Tertiary, modifier = Modifier.size(16.dp))
                }
                if (account != null && settings.librarySource == LibrarySource.STREMIO) {
                    GroupDivider()
                    // The row itself is the action; a second "Sync" label on the right said the
                    // same thing twice.
                    GroupRow(onClick = model::syncNow) {
                        WpText("Sync now", WpType.Body, Wp.Accent, Modifier.weight(1f))
                        if (state.sync.busy) Spinner(size = 18.dp)
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
        }

        item {
            InsetGroup(header = "Addons") {
                GroupRow(onClick = { model.showAddons(true) }) {
                    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                        WpText("Installed addons", WpType.Body, Wp.Label)
                        val enabled = state.addons.count { it.enabled }
                        WpText(
                            when {
                                state.addons.isEmpty() -> "Cinemeta and Torrentio"
                                enabled == state.addons.size -> "${state.addons.size} installed"
                                else -> "$enabled of ${state.addons.size} enabled"
                            },
                            WpType.Micro,
                            Wp.SecondaryLabel,
                            Modifier.padding(top = 1.dp),
                        )
                    }
                    Icon(WpIcons.ChevronRight, contentDescription = null, tint = Wp.Tertiary, modifier = Modifier.size(16.dp))
                }
            }
            Spacer(Modifier.height(18.dp))
        }

        item {
            InsetGroup(header = "Subtitles") {
                GroupRow(onClick = { model.showSubtitleSettings(true) }) {
                    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                        WpText("Subtitle appearance", WpType.Body, Wp.Label)
                        WpText(
                            settings.subtitles.summary(),
                            WpType.Micro,
                            Wp.SecondaryLabel,
                            Modifier.padding(top = 1.dp),
                        )
                    }
                    Icon(WpIcons.ChevronRight, contentDescription = null, tint = Wp.Tertiary, modifier = Modifier.size(16.dp))
                }
            }
            Spacer(Modifier.height(18.dp))
        }

        item {
            PlaybackEngineSettings(model, state)
            Spacer(Modifier.height(18.dp))
        }

        item {
            InsetGroup(
                header = "Rooms",
                footer = if (settings.localRooms) {
                    "Guests must be on this Wi-Fi and scan your code."
                } else {
                    "A room code works from any network through the relay."
                },
            ) {
                SwitchRow(
                    title = "Host on this Wi-Fi",
                    checked = settings.localRooms,
                    onChange = { model.updateSettings(settings.copy(localRooms = it)) },
                )
                if (!settings.localRooms) {
                    GroupDivider()
                    GroupRow(onClick = null, modifier = Modifier.heightIn64()) {
                        WpText("Relay server", WpType.Body, Wp.Label)
                        Spacer(Modifier.width(16.dp))
                        CommitTextField(
                            value = settings.relayUrl,
                            onCommit = { model.updateSettings(settings.copy(relayUrl = it.trim())) },
                            modifier = Modifier.weight(1f),
                            placeholder = "wss://…",
                            style = WpType.Sub,
                            keyboardType = KeyboardType.Uri,
                            alignment = TextAlign.End,
                            ellipsize = true,
                        )
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
        }

        item {
            InsetGroup(header = "Storage") {
                GroupRow(onClick = { storageOpen = true }) {
                    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                        WpText("Tandem cache", WpType.Body, Wp.Label)
                        val total = state.storageTotal
                        WpText(
                            if (state.storage.isEmpty()) "Measuring…" else StorageAudit.format(total),
                            WpType.Micro,
                            Wp.SecondaryLabel,
                            Modifier.padding(top = 1.dp),
                        )
                    }
                    Icon(WpIcons.ChevronRight, contentDescription = null, tint = Wp.Tertiary, modifier = Modifier.size(16.dp))
                }
            }
            Spacer(Modifier.height(18.dp))
        }

        item {
            InsetGroup(header = "Updates") {
                GroupRow(onClick = null) {
                    WpText("Version", WpType.Body, Wp.Label, Modifier.weight(1f))
                    WpText(BuildConfig.VERSION_NAME, WpType.Body, Wp.SecondaryLabel)
                }
                GroupDivider()
                UpdateRows(model, state)
            }
            Spacer(Modifier.height(18.dp))
        }

        item {
            InsetGroup(header = "Artwork") { ArtworkRow() }
            Spacer(Modifier.height(18.dp))
        }

        item {
            InsetGroup {
                GroupRow(onClick = { aboutOpen = true }) {
                    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                        WpText("About Tandem", WpType.Body, Wp.Label)
                        WpText(
                            "Version ${BuildConfig.VERSION_NAME} · MIT licence",
                            WpType.Micro,
                            Wp.SecondaryLabel,
                            Modifier.padding(top = 1.dp),
                        )
                    }
                    Icon(WpIcons.ChevronRight, contentDescription = null, tint = Wp.Tertiary, modifier = Modifier.size(16.dp))
                }
            }
            Spacer(Modifier.height(24.dp))
        }

        item {
            WpText(
                "Tandem is not affiliated with, endorsed or sponsored by Stremio. " +
                    "Stremio is a trademark of its respective owner.",
                WpType.Micro,
                Wp.SecondaryLabel,
                Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(24.dp))
        }
    }

    // Account, add-on and library sheets live in TandemApp: they can be opened from any tab and
    // must keep the same chrome wherever they come from.
    if (storageOpen) StorageSheet(model, state, onDismiss = { storageOpen = false })
    if (aboutOpen) AboutSheet(onDismiss = { aboutOpen = false })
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

/** Extra height on field rows keeps the text caret handle off the row divider (K4). */
private fun Modifier.heightIn64(): Modifier = this.heightIn(min = 64.dp)

/** Poster pipeline health, so a blank grid can be diagnosed on the phone itself. */
@Composable
private fun ArtworkRow() {
    val diagnostics by ImageDiagnostics.state.collectAsState()
    val failure = diagnostics.lastFailure
    GroupRow(onClick = null) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            WpText("Artwork", WpType.Body, Wp.Label)
            if (failure != null && failure.host != "unknown") {
                WpText(
                    "Last failure: ${failure.host} · ${failure.reason}",
                    WpType.Micro,
                    Wp.SecondaryLabel,
                    Modifier.padding(top = 1.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        WpText(
            diagnostics.summary ?: "No posters yet",
            WpType.Sub,
            if (diagnostics.loaded == 0 && diagnostics.failed > 0) Wp.Red else Wp.SecondaryLabel,
        )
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

    InsetGroup(header = "Playback engine") {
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
