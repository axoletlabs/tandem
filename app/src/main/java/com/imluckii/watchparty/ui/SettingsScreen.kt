package com.imluckii.watchparty.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.imluckii.watchparty.BuildConfig
import com.imluckii.watchparty.engine.EngineMode
import com.imluckii.watchparty.engine.EnginePhase
import com.imluckii.watchparty.update.UpdatePhase

@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun SettingsScreen(model: WatchPartyModel, state: UiState) {
    val pullState = rememberPullToRefreshState()
    val refreshing = state.update.phase == UpdatePhase.CHECKING
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = model::checkForUpdates,
        state = pullState,
        modifier = Modifier.fillMaxSize(),
        indicator = {
            if (refreshing || pullState.distanceFraction > 0.05f) {
                Spinner(size = 22.dp, color = Wp.Accent, modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 12.dp))
            }
        },
    ) { SettingsContent(model, state) }
}

@Composable
private fun SettingsContent(model: WatchPartyModel, state: UiState) {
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
            InsetGroup(header = "Profile", footer = "Your name shows to other people in the room.") {
                GroupRow(onClick = null) {
                    WpText("Name", WpType.Body, Wp.Label)
                    Spacer(Modifier.width(12.dp))
                    CommitTextField(
                        value = settings.name,
                        onCommit = { model.updateSettings(settings.copy(name = it.trim())) },
                        modifier = Modifier.weight(1f),
                        placeholder = "Add your name",
                        alignment = TextAlign.End,
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
        }

        item {
            InsetGroup(header = "Playback engine") {
                RadioRow(
                    title = "Stremio engine",
                    subline = "Uses the Stremio app running on this device",
                    selected = settings.engineMode == EngineMode.STREMIO,
                    onClick = { model.updateSettings(settings.copy(engineMode = EngineMode.STREMIO)) },
                )
                GroupDivider()
                RadioRow(
                    title = "Built-in engine",
                    subline = "Torrents download inside the app",
                    selected = settings.engineMode == EngineMode.STANDALONE,
                    onClick = { model.updateSettings(settings.copy(engineMode = EngineMode.STANDALONE)) },
                )
                if (settings.engineMode == EngineMode.STREMIO) {
                    GroupDivider()
                    GroupRow(onClick = null) {
                        WpText("Server URL", WpType.Body, Wp.Label)
                        Spacer(Modifier.width(12.dp))
                        CommitTextField(
                            value = settings.stremioUrl,
                            onCommit = { model.updateSettings(settings.copy(stremioUrl = it.trim())) },
                            modifier = Modifier.weight(1f),
                            placeholder = "http://127.0.0.1:11470",
                            keyboardType = KeyboardType.Uri,
                            alignment = TextAlign.End,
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
                footer = "Rooms join by code over the relay. Nearby guests can use the local address instead.",
            ) {
                SwitchRow(
                    title = "Local network rooms",
                    checked = settings.localRooms,
                    onChange = { model.updateSettings(settings.copy(localRooms = it)) },
                )
                if (settings.localRooms) {
                    GroupDivider()
                    GroupRow(onClick = null) {
                        WpText("Relay server", WpType.Body, Wp.Label)
                        Spacer(Modifier.width(12.dp))
                        CommitTextField(
                            value = settings.relayUrl,
                            onCommit = { model.updateSettings(settings.copy(relayUrl = it.trim())) },
                            modifier = Modifier.weight(1f),
                            placeholder = "wss://…",
                            keyboardType = KeyboardType.Uri,
                            alignment = TextAlign.End,
                        )
                    }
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
                                    "WatchParty ${manifest.versionName}",
                                    WpType.Body,
                                    Wp.Label,
                                )
                                if (manifest.changelog.isNotBlank()) {
                                    WpText(
                                        manifest.changelog.trim(),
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

@Composable
private fun EngineAvailabilityLabel(state: UiState) {
    val status = state.engineStatus
    val probing = status.phase == EnginePhase.CHECKING
    when {
        probing -> Row(verticalAlignment = Alignment.CenterVertically) {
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
