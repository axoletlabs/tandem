package com.imluckii.cinepair.ui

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
import com.imluckii.cinepair.BuildConfig
import com.imluckii.cinepair.data.StorageAudit
import com.imluckii.cinepair.images.ImageDiagnostics
import com.imluckii.cinepair.update.UpdatePhase

@Composable
fun SettingsScreen(model: CinepairModel, state: UiState) {
    SettingsContent(model, state)
}

@Composable
private fun SettingsContent(model: CinepairModel, state: UiState) {
    val settings = state.settings
    val account = state.account
    var storageOpen by remember { mutableStateOf(false) }
    // Sizes are on disk: measure them off the main thread whenever this screen opens.
    LaunchedEffect(Unit) { model.refreshStorage() }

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
            InsetGroup(
                header = "Stremio account",
                footer = if (account == null) {
                    "Without an account the library, watched marks and resume points stay on this " +
                        "phone only. Signing in makes them the ones in the Stremio apps."
                } else {
                    "Library, watched marks and resume points are the same records the Stremio " +
                        "apps use. Changes save as you make them."
                },
            ) {
                GroupRow(onClick = { model.showAccount(true) }) {
                    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                        WpText(
                            if (account == null) "Sign in to Stremio" else account.email.ifBlank { "Stremio account" },
                            WpType.Body,
                            if (account == null) Wp.Accent else Wp.Label,
                        )
                        WpText(
                            when {
                                account == null -> "Use the library you already have there."
                                state.syncing -> "Syncing…"
                                state.lastSyncAt > 0 -> "Last synced at " + java.text.SimpleDateFormat(
                                    "HH:mm",
                                    java.util.Locale.getDefault(),
                                ).format(java.util.Date(state.lastSyncAt))
                                else -> "Signed in."
                            },
                            WpType.Micro,
                            Wp.SecondaryLabel,
                            Modifier.padding(top = 1.dp),
                        )
                    }
                    Icon(WpIcons.ChevronRight, contentDescription = null, tint = Wp.Tertiary, modifier = Modifier.size(16.dp))
                }
                if (account != null) {
                    GroupDivider()
                    GroupRow(onClick = model::syncNow) {
                        WpText("Sync now", WpType.Body, Wp.Label, Modifier.weight(1f))
                        WpText(if (state.syncing) "Syncing…" else "Sync", WpType.Sub, Wp.Accent)
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
        }

        item {
            InsetGroup(
                header = "Addons",
                footer = if (state.account == null) {
                    "Addons supply catalogs, details, sources and subtitles. Without a Stremio " +
                        "account they stay on this phone."
                } else {
                    "The same addon set the Stremio apps use. Order decides which sources show first."
                },
            ) {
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
            InsetGroup(
                header = "Server",
                footer = state.engineTestMessage ?: "The server turns a torrent into a video stream. " +
                    "This phone's Stremio app starts fastest; the built-in engine needs nothing else " +
                    "installed but is slower to start.",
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
                    subline = "Cinepair downloads the torrent itself. No Stremio needed.",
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
                    "Guests must be on this Wi-Fi and scan your code. Nothing leaves the network."
                } else {
                    "A room code works from any network through the relay. Turn on Host on this " +
                        "Wi-Fi to keep the room on your own network instead."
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
            InsetGroup(
                header = "Storage",
                footer = "Artwork and catalogs rebuild themselves. Torrent pieces are deleted as soon as playback ends.",
            ) {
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
            InsetGroup(
                header = "Updates",
                footer = "Artwork shows how many posters and stills loaded this session; if it stays at 0, the image CDN is unreachable on this network.",
            ) {
                ArtworkRow()
                GroupDivider()
                GroupRow(onClick = null) {
                    WpText("Version", WpType.Body, Wp.Label, Modifier.weight(1f))
                    WpText(BuildConfig.VERSION_NAME, WpType.Body, Wp.SecondaryLabel)
                }
                GroupDivider()
                UpdateRows(model, state)
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (storageOpen) StorageSheet(model, state, onDismiss = { storageOpen = false })
    if (state.accountSheet) AccountSheet(model, state, onDismiss = { model.showAccount(false) })
    if (state.addonSheet) AddonsSheet(model, state, onDismiss = { model.showAddons(false) })
}

/** Update controls: progress while it runs, the reason and a retry when it stops. */
@Composable
private fun UpdateRows(model: CinepairModel, state: UiState) {
    val update = state.update
    GroupRow(onClick = model::checkForUpdates) {
        WpText("Check for updates", WpType.Body, Wp.Accent, Modifier.weight(1f))
        when (update.phase) {
            UpdatePhase.CHECKING -> Spinner(size = 18.dp)
            UpdatePhase.DOWNLOADING -> WpText(
                "Downloading ${(update.progress * 100).toInt()}%",
                WpType.Sub,
                Wp.SecondaryLabel,
            )
            UpdatePhase.VERIFYING -> WpText("Verifying…", WpType.Sub, Wp.SecondaryLabel)
            UpdatePhase.INSTALLING -> WpText("Installing…", WpType.Sub, Wp.SecondaryLabel)
            UpdatePhase.UP_TO_DATE -> WpText("Up to date", WpType.Sub, Wp.SecondaryLabel)
            UpdatePhase.READY -> WpText("Ready to install", WpType.Sub, Wp.Accent)
            UpdatePhase.AVAILABLE -> WpText("Available", WpType.Sub, Wp.Accent)
            UpdatePhase.ERROR -> WpText("Failed", WpType.Sub, Wp.Red)
            UpdatePhase.IDLE -> Unit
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
        GroupRow(onClick = null) {
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                WpText(error, WpType.Sub, Wp.Red, maxLines = 3, overflow = TextOverflow.Ellipsis)
                WpText(
                    "Try again",
                    WpType.SubMedium,
                    Wp.Accent,
                    Modifier
                        .padding(top = 6.dp)
                        .heightIn(min = 32.dp)
                        .clickableNoRipple(model::downloadUpdate),
                )
            }
        }
    }
    update.available?.let { manifest ->
        if (update.phase == UpdatePhase.AVAILABLE || update.phase == UpdatePhase.READY ||
            update.phase == UpdatePhase.DOWNLOADING || update.phase == UpdatePhase.VERIFYING ||
            update.phase == UpdatePhase.INSTALLING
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
                    when (update.phase) {
                        UpdatePhase.AVAILABLE -> WpText(
                            "Download update",
                            WpType.SubMedium,
                            Wp.Accent,
                            Modifier
                                .padding(top = 8.dp)
                                .heightIn(min = 32.dp)
                                .clickableNoRipple(model::downloadUpdate),
                        )
                        UpdatePhase.READY -> WpText(
                            "Install update",
                            WpType.SubMedium,
                            Wp.Accent,
                            Modifier
                                .padding(top = 8.dp)
                                .heightIn(min = 32.dp)
                                .clickableNoRipple(model::installUpdate),
                        )
                        UpdatePhase.INSTALLING -> WpText(
                            "Finish in the Android installer.",
                            WpType.Micro,
                            Wp.SecondaryLabel,
                            Modifier.padding(top = 6.dp),
                        )
                        else -> Unit
                    }
                }
            }
        }
    }
}

/** Every cache the app owns, with its own Clear: the split is the diagnosis. */
@Composable
private fun StorageSheet(model: CinepairModel, state: UiState, onDismiss: () -> Unit) {
    WpSheet(onDismiss = onDismiss) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            WpText("Storage", WpType.Title, Wp.Label, Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .size(WpMetrics.MinTouch)
                    .clickableNoRipple(onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                WpText("Done", WpType.SubMedium, Wp.Accent)
            }
        }
        WpText(
            "${StorageAudit.format(state.storageTotal)} used",
            WpType.Sub,
            Wp.SecondaryLabel,
            Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        InsetGroup {
            val buckets = state.storage
            if (buckets.isEmpty()) {
                GroupRow(onClick = null) {
                    WpText("Measuring…", WpType.Body, Wp.SecondaryLabel)
                }
            }
            buckets.forEachIndexed { index, bucket ->
                if (index > 0) GroupDivider()
                GroupRow(onClick = null) {
                    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                        WpText(bucket.label, WpType.Body, Wp.Label)
                        WpText(bucket.detail, WpType.Micro, Wp.SecondaryLabel, Modifier.padding(top = 1.dp))
                    }
                    WpText(StorageAudit.format(bucket.bytes), WpType.Sub, Wp.SecondaryLabel)
                    if (bucket.bytes > 0) {
                        Spacer(Modifier.width(14.dp))
                        WpText(
                            "Clear",
                            WpType.SubMedium,
                            Wp.Accent,
                            Modifier
                                .heightIn(min = WpMetrics.MinTouch)
                                .clickableNoRipple { model.clearStorage(bucket.id) },
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        WpText(
            "Clearing artwork or catalogs only means fetching them again. Clearing torrent downloads stops nothing that is playing.",
            WpType.Micro,
            Wp.SecondaryLabel,
            Modifier.padding(horizontal = 16.dp),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.navigationBarsPadding().height(16.dp))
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
