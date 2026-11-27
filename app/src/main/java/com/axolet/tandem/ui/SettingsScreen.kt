package com.axolet.tandem.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.axolet.tandem.BuildConfig
import com.axolet.tandem.data.StorageAudit
import com.axolet.tandem.data.StorageBucket
import com.axolet.tandem.images.ImageDiagnostics
import com.axolet.tandem.update.UpdatePhase
import com.axolet.tandem.update.UpdateState

@Composable
fun SettingsScreen(model: TandemModel, state: UiState) {
    SettingsContent(model, state)
}

@Composable
private fun SettingsContent(model: TandemModel, state: UiState) {
    val settings = state.settings
    val account = state.account
    var storageOpen by remember { mutableStateOf(false) }
    // Sizes are on disk: measure them off the main thread whenever this screen opens.
    LaunchedEffect(Unit) { model.refreshStorage() }
    // The update check lives here now: opening Settings is the automatic check, and its result
    // is right below. Home only gets a one-line notice.
    LaunchedEffect(Unit) { model.checkForUpdates() }

    LazyColumn(
        Modifier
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
            // The radio sublines already say what each server choice does, so the group carries
            // no footer of its own. Only a failed test keeps its footer: the row's trailing
            // "Working" needs no explanation, but "No answer" does.
            InsetGroup(
                header = "Server",
                footer = if (state.engineAvailable == false) state.engineTestMessage else null,
            ) {
                RadioRow(
                    title = "This phone's Stremio app",
                    subline = "Borrows Stremio's downloader. Fastest start; needs Stremio installed.",
                    selected = settings.enginePreset == EnginePreset.STREMIO_APP,
                    onClick = { model.selectEnginePreset(EnginePreset.STREMIO_APP) },
                )
                GroupDivider()
                RadioRow(
                    title = "Built-in engine",
                    subline = "Tandem downloads the torrent itself. No Stremio needed.",
                    selected = settings.enginePreset == EnginePreset.BUILT_IN,
                    onClick = { model.selectEnginePreset(EnginePreset.BUILT_IN) },
                )
                GroupDivider()
                RadioRow(
                    title = "Custom URL",
                    subline = "A Stremio server running elsewhere on your network.",
                    selected = settings.enginePreset == EnginePreset.CUSTOM,
                    onClick = { model.selectEnginePreset(EnginePreset.CUSTOM) },
                )
                if (settings.enginePreset == EnginePreset.CUSTOM) {
                    GroupDivider()
                    GroupRow(onClick = null, modifier = Modifier.heightIn64()) {
                        WpText("Address", WpType.Body, Wp.Label)
                        Spacer(Modifier.width(16.dp))
                        CommitTextField(
                            value = settings.stremioUrl,
                            onCommit = { model.updateSettings(settings.copy(stremioUrl = it.trim())) },
                            modifier = Modifier.weight(1f),
                            placeholder = "http://192.168.1.10:11470",
                            style = WpType.Sub,
                            keyboardType = KeyboardType.Uri,
                            alignment = TextAlign.End,
                            ellipsize = true,
                        )
                    }
                }
                GroupDivider()
                GroupRow(onClick = model::probeEngine) {
                    WpText("Test", WpType.Body, Wp.Accent, Modifier.weight(1f))
                    EngineAvailabilityLabel(state)
                }
                if (settings.enginePreset == EnginePreset.STREMIO_APP) {
                    GroupDivider()
                    GroupRow(onClick = model::openStremio) {
                        WpText("Open Stremio", WpType.Body, Wp.Label, Modifier.weight(1f))
                        Icon(
                            WpIcons.ArrowUpRight,
                            contentDescription = null,
                            tint = Wp.SecondaryLabel,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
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
            // The sheet is the breakdown. This row is only the total.
            InsetGroup(header = "Storage") {
                GroupRow(onClick = { storageOpen = true }) {
                    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                        WpText("Storage used", WpType.Body, Wp.Label)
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
            Spacer(Modifier.height(24.dp))
        }
    }

    if (storageOpen) StorageSheet(model, state, onDismiss = { storageOpen = false })
    if (state.accountSheet) AccountSheet(model, state, onDismiss = { model.showAccount(false) })
    if (state.addonSheet) AddonsSheet(model, state, onDismiss = { model.showAddons(false) })
}

/**
 * Update controls. Checking happens by opening this screen, so the row states the answer rather
 * than asking for a tap; the row is still tappable for a manual re-check. Progress, the reason a
 * failure stopped, and the install step stay in the same group, in iOS wording.
 */
@Composable
private fun UpdateRows(model: TandemModel, state: UiState) {
    val update = state.update
    GroupRow(onClick = model::checkForUpdates) {
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            WpText(
                when (update.phase) {
                    UpdatePhase.AVAILABLE -> "Update available"
                    UpdatePhase.READY -> "Ready to install"
                    UpdatePhase.DOWNLOADING -> "Downloading"
                    UpdatePhase.VERIFYING -> "Verifying"
                    UpdatePhase.INSTALLING -> "Installing"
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
    update.error?.takeIf { update.phase == UpdatePhase.ERROR }?.let { error ->
        GroupDivider()
        GroupRow(onClick = if (update.available != null) model::downloadUpdate else model::checkForUpdates) {
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                WpText(error, WpType.Sub, Wp.Red, maxLines = 2, overflow = TextOverflow.Ellipsis)
                WpText("Try again", WpType.SubMedium, Wp.Accent, Modifier.padding(top = 4.dp))
            }
        }
    }
    val manifest = update.available
    if (manifest != null && (update.phase == UpdatePhase.AVAILABLE || update.phase == UpdatePhase.READY ||
            update.phase == UpdatePhase.DOWNLOADING || update.phase == UpdatePhase.VERIFYING ||
            update.phase == UpdatePhase.INSTALLING)
    ) {
        GroupDivider()
        GroupRow(onClick = null) {
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                WpText("What's new in ${manifest.versionName}", WpType.Body, Wp.Label)
                val notes = updateNotes(manifest.versionName, manifest.changelog)
                if (notes.isNotBlank()) {
                    WpText(
                        notes,
                        WpType.Sub,
                        Wp.SecondaryLabel,
                        Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
        if (update.phase == UpdatePhase.AVAILABLE || update.phase == UpdatePhase.READY) {
            GroupDivider()
            GroupRow(onClick = if (update.phase == UpdatePhase.READY) model::installUpdate else model::downloadUpdate) {
                WpText(
                    if (update.phase == UpdatePhase.READY) "Install update" else "Download update",
                    WpType.Body,
                    Wp.Accent,
                    Modifier.weight(1f),
                )
                Icon(WpIcons.ChevronRight, contentDescription = null, tint = Wp.Tertiary, modifier = Modifier.size(16.dp))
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
    UpdatePhase.ERROR -> "Tap to try again."
}

/** Every cache the app owns. Sizes share one column. Clear keeps its own slot. */
@Composable
private fun StorageSheet(model: TandemModel, state: UiState, onDismiss: () -> Unit) {
    WpSheet(onDismiss = onDismiss) {
        SheetTitleRow("Storage", onDismiss = onDismiss)
        val buckets = state.storage
        if (buckets.isEmpty()) {
            WpText(
                "Measuring…",
                WpType.Sub,
                Wp.SecondaryLabel,
                Modifier.padding(horizontal = WpMetrics.GroupTextInset, vertical = 8.dp),
            )
        } else {
            Row(
                Modifier
                    .padding(horizontal = WpMetrics.GroupTextInset)
                    .padding(top = 4.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WpText(
                    StorageAudit.format(state.storageTotal),
                    WpType.Title.copy(fontFeatureSettings = "tnum"),
                    Wp.Label,
                )
                Spacer(Modifier.width(8.dp))
                WpText("used", WpType.Sub, Wp.SecondaryLabel)
            }
            InsetGroup(footer = "Clearing does not stop playback.") {
                buckets.forEachIndexed { index, bucket ->
                    if (index > 0) GroupDivider()
                    StorageBucketRow(bucket, onClear = { model.clearStorage(bucket.id) })
                }
            }
        }
        Spacer(Modifier.navigationBarsPadding().height(16.dp))
    }
}

/**
 * Name on the left, size in a fixed column, Clear in a fixed slot.
 * The slot stays when there is nothing to clear, so a 0 B row cannot shift the figures.
 */
@Composable
private fun StorageBucketRow(bucket: StorageBucket, onClear: () -> Unit) {
    GroupRow(onClick = null) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            WpText(bucket.label, WpType.Body, Wp.Label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (bucket.detail.isNotBlank()) {
                WpText(
                    bucket.detail,
                    WpType.Micro,
                    Wp.SecondaryLabel,
                    Modifier.padding(top = 2.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        WpText(
            StorageAudit.format(bucket.bytes),
            WpType.Sub.copy(fontFeatureSettings = "tnum"),
            Wp.SecondaryLabel,
            Modifier.width(76.dp),
            maxLines = 1,
            overflow = TextOverflow.Clip,
            textAlign = TextAlign.End,
        )
        Box(
            Modifier
                .padding(start = 12.dp)
                .width(52.dp)
                .heightIn(min = WpMetrics.MinTouch)
                .then(
                    if (bucket.bytes > 0L) Modifier.clickableNoRipple(onClear) else Modifier,
                ),
            contentAlignment = Alignment.CenterEnd,
        ) {
            if (bucket.bytes > 0L) {
                WpText("Clear", WpType.SubMedium, Wp.Accent)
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
private fun EngineAvailabilityLabel(state: UiState) {
    when {
        state.engineChecking -> Row(verticalAlignment = Alignment.CenterVertically) {
            Spinner(size = 16.dp)
            Spacer(Modifier.width(8.dp))
            WpText("Checking…", WpType.Sub, Wp.SecondaryLabel)
        }
        state.engineAvailable == true -> WpText("Working", WpType.Sub, Wp.Accent)
        state.engineAvailable == false -> WpText("No answer", WpType.Sub, Wp.Red)
        else -> WpText("Not tested", WpType.Sub, Wp.SecondaryLabel)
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
