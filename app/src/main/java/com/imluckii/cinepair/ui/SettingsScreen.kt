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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.imluckii.cinepair.BuildConfig
import com.imluckii.cinepair.engine.EngineMode
import com.imluckii.cinepair.images.ImageDiagnostics
import com.imluckii.cinepair.update.UpdatePhase

@Composable
fun SettingsScreen(model: CinepairModel, state: UiState) {
    SettingsContent(model, state)
}

@Composable
private fun SettingsContent(model: CinepairModel, state: UiState) {
    val settings = state.settings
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
                header = "Playback engine",
                footer = "The Stremio engine borrows the Stremio app already on this phone: " +
                    "it starts in seconds, but needs Stremio installed and running. The built-in " +
                    "engine handles the torrent itself, so it works without Stremio — slower to " +
                    "start and heavier on battery.",
            ) {
                RadioRow(
                    title = "Stremio engine",
                    subline = "Shares the Stremio app's downloader. Fastest start, needs Stremio.",
                    selected = settings.engineMode == EngineMode.STREMIO,
                    onClick = { model.updateSettings(settings.copy(engineMode = EngineMode.STREMIO)) },
                )
                GroupDivider()
                RadioRow(
                    title = "Built-in engine",
                    subline = "Downloads inside Cinepair. No Stremio needed, slower to start.",
                    selected = settings.engineMode == EngineMode.STANDALONE,
                    onClick = { model.updateSettings(settings.copy(engineMode = EngineMode.STANDALONE)) },
                )
                if (settings.engineMode == EngineMode.STREMIO) {
                    GroupDivider()
                    GroupRow(onClick = null, modifier = Modifier.heightIn64()) {
                        WpText("Server URL", WpType.Body, Wp.Label)
                        Spacer(Modifier.width(16.dp))
                        CommitTextField(
                            value = settings.stremioUrl,
                            onCommit = { model.updateSettings(settings.copy(stremioUrl = it.trim())) },
                            modifier = Modifier.weight(1f),
                            placeholder = "http://127.0.0.1:11470",
                            style = WpType.Sub,
                            keyboardType = KeyboardType.Uri,
                            alignment = TextAlign.End,
                            ellipsize = true,
                        )
                    }
                }
                GroupDivider()
                GroupRow(onClick = model::probeEngine) {
                    WpText("Check connection", WpType.Body, Wp.Accent, Modifier.weight(1f))
                    EngineAvailabilityLabel(state)
                }
                if (settings.engineMode == EngineMode.STREMIO) {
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
                GroupRow(onClick = model::checkForUpdates) {
                    WpText("Check for updates", WpType.Body, Wp.Accent, Modifier.weight(1f))
                    if (state.update.phase == UpdatePhase.CHECKING) {
                        Spinner(size = 18.dp)
                    } else {
                        val trailing = when (state.update.phase) {
                            UpdatePhase.UP_TO_DATE -> "Up to date"
                            UpdatePhase.READY -> "Ready to install"
                            UpdatePhase.ERROR -> "Failed"
                            UpdatePhase.DOWNLOADING -> "Downloading"
                            UpdatePhase.AVAILABLE -> "Available"
                            else -> null
                        }
                        if (trailing != null) {
                            WpText(
                                trailing,
                                WpType.Sub,
                                if (state.update.phase == UpdatePhase.ERROR) Wp.Red else Wp.SecondaryLabel,
                            )
                        }
                    }
                }
                state.update.error?.takeIf { state.update.phase == UpdatePhase.ERROR }?.let { error ->
                    GroupDivider()
                    GroupRow(onClick = null) {
                        WpText(error, WpType.Sub, Wp.Red, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
                state.update.available?.let { manifest ->
                    if (state.update.phase == UpdatePhase.AVAILABLE || state.update.phase == UpdatePhase.READY) {
                        GroupDivider()
                        GroupRow(onClick = null) {
                            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                                WpText(
                                    "Cinepair ${manifest.versionName}",
                                    WpType.Body,
                                    Wp.Label,
                                )
                                val notes = updateNotes(manifest.versionName, manifest.changelog)
                                if (notes.isNotBlank()) {
                                    WpText(
                                        notes,
                                        WpType.Sub,
                                        Wp.SecondaryLabel,
                                        Modifier.padding(top = 2.dp),
                                        maxLines = 4,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (state.update.phase == UpdatePhase.DOWNLOADING) {
                                    Spacer(Modifier.height(8.dp))
                                    UpdateProgressLine(state.update.progress)
                                } else {
                                    WpText(
                                        if (state.update.phase == UpdatePhase.READY) "Install update" else "Download update",
                                        WpType.SubMedium,
                                        Wp.Accent,
                                        Modifier
                                            .padding(top = 6.dp)
                                            .clickableNoRipple {
                                                if (state.update.phase == UpdatePhase.READY) model.installUpdate() else model.downloadUpdate()
                                            },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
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
        state.engineAvailable == true -> WpText("Available", WpType.Sub, Wp.SecondaryLabel)
        state.engineAvailable == false -> WpText("Not available", WpType.Sub, Wp.Red)
        else -> WpText("Not checked", WpType.Sub, Wp.SecondaryLabel)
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
