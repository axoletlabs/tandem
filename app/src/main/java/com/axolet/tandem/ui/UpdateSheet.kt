package com.axolet.tandem.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.axolet.tandem.BuildConfig
import com.axolet.tandem.update.UpdatePhase
import com.axolet.tandem.update.UpdateState

/** Opened from both the Home notice and the Settings update row. */
@Composable
fun UpdateSheet(model: TandemModel, state: UiState, onDismiss: () -> Unit) {
    val update = state.update
    val manifest = update.available
    val summary = remember(manifest?.changelog, manifest?.versionName) {
        manifest?.let { updateSummary(it.changelog, it.versionName) }
    }

    val historyScroll = rememberLazyListState()
    var archiveOpen by rememberSaveable { mutableStateOf(false) }
    var selected by rememberSaveable { mutableStateOf<Int?>(null) }
    val loaded = rememberChangelog()
    val releases = loaded?.releases
    val earlier = remember(releases, manifest?.versionName) {
        earlierReleases(releases.orEmpty(), manifest?.versionName)
    }
    val current = selected?.let(earlier::getOrNull)
    val showingArchive = archiveOpen && current == null && releases != null
    val detail = current ?: releases?.firstOrNull()
    val banners = detail?.let { loaded?.bannersFor(it.version) }.orEmpty()
    val onBack: (() -> Unit)? = when {
        current != null -> ({ selected = null })
        showingArchive -> ({ archiveOpen = false })
        else -> null
    }
    WpSheet(onDismiss = onDismiss, modal = !state.playback.visible, onBackToParent = onBack) { sheet ->
        Column(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 520.dp).fillMaxWidth().navigationBarsPadding()) {
            SheetTitleRow(if (onBack == null) "Software update" else "Release notes", onDismiss = sheet::close, onBack = onBack)
            if (showingArchive) {
                LazyColumn(
                    modifier = Modifier.weight(1f, fill = false).heightIn(max = LocalTandemLayout.current.height * 0.65f),
                    state = historyScroll,
                    contentPadding = PaddingValues(horizontal = WpMetrics.ScreenMargin, vertical = 8.dp),
                ) {
                    item {
                        WpText(
                            "Earlier releases", WpType.Sub, Wp.SecondaryLabel,
                            Modifier.padding(bottom = 8.dp).semantics { heading() },
                        )
                    }
                    itemsIndexed(earlier) { index, release ->
                        if (index > 0) GroupDivider(indent = 0.dp)
                        ArchiveRow(release) { selected = index }
                    }
                }
            } else {
                val showEarlier = current == null && earlier.isNotEmpty()
                key(selected) {
                    SheetScrollBody(Modifier.padding(top = 10.dp, bottom = if (showEarlier) 12.dp else 20.dp)) {
                        if (current == null) UpdateGroup(model, update)
                        Column(Modifier.padding(horizontal = WpMetrics.ScreenMargin)) {
                            if (current == null) Spacer(Modifier.height(18.dp))
                            when {
                                current == null && manifest != null -> ReleaseDetail(
                                    "What's new in ${manifest.versionName}", summary, manifest.banners, compact = true,
                                )
                                detail != null -> ReleaseDetail(
                                    if (current == null) "What's new" else detail.label,
                                    releaseSummary(detail.notes, detail.copy), banners, compact = current == null,
                                )
                                releases == null -> Spinner(size = 20.dp)
                                else -> WpText("Release notes are unavailable.", WpType.Sub, Wp.SecondaryLabel)
                            }
                        }
                    }
                }
                if (showEarlier) {
                    Column(Modifier.padding(horizontal = WpMetrics.ScreenMargin)) {
                        GroupDivider(indent = 0.dp)
                        GroupRow(onClick = { archiveOpen = true }, contentPadding = 0.dp) {
                            WpText("Earlier releases", WpType.SubMedium, Wp.SecondaryLabel, Modifier.weight(1f))
                            ArchiveChevron()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdateGroup(model: TandemModel, update: UpdateState) {
    val manifest = update.available
    InsetGroup {
        GroupRow {
            WpText("Version", WpType.Body, modifier = Modifier.weight(1f))
            WpText(BuildConfig.VERSION_NAME, WpType.Body, Wp.SecondaryLabel)
        }
        GroupDivider()
        val canCheck = update.phase == UpdatePhase.UP_TO_DATE || update.phase == UpdatePhase.IDLE
        GroupRow(onClick = if (canCheck) model::checkForUpdates else null) {
            WpText("Status", WpType.Body, modifier = Modifier.weight(1f))
            if (update.phase == UpdatePhase.CHECKING) {
                Spinner(size = 18.dp)
                Spacer(Modifier.width(8.dp))
            }
            WpText(
                update.phase.statusLabel(), WpType.SubMedium,
                if (canCheck) Wp.Accent else Wp.SecondaryLabel,
                Modifier.widthIn(max = 190.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (!canCheck && update.phase != UpdatePhase.CHECKING) {
            GroupDivider()
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                UpdateAction(model, update)
            }
        }
    }
    Column(Modifier.padding(horizontal = WpMetrics.GroupTextInset)) {
        if (update.phase == UpdatePhase.MIGRATION) {
            Spacer(Modifier.height(16.dp))
            val separateApp = manifest?.packageName?.let { it != BuildConfig.APPLICATION_ID } ?: false
            WpText(
                if (separateApp) {
                    "This release installs as a separate app, so Android can't upgrade this " +
                        "copy. Install it from the download page, then remove this one. " +
                        "Signing in to Stremio brings your library back."
                } else {
                    "This release is signed with a new key, so Android can't install it " +
                        "over this copy. Uninstall Tandem, then install it from the " +
                        "download page. Signing in to Stremio brings your library back."
                },
                WpType.Sub,
            )
        }
        if (update.error != null) {
            Spacer(Modifier.height(16.dp))
            WpText(
                update.error,
                WpType.Sub,
                Wp.Red,
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

internal fun UpdatePhase.statusLabel(): String = when (this) {
    UpdatePhase.IDLE -> "Check for updates"
    UpdatePhase.CHECKING -> "Checking…"
    UpdatePhase.UP_TO_DATE -> "Up to date"
    UpdatePhase.AVAILABLE -> "Update available"
    UpdatePhase.DOWNLOADING -> "Downloading"
    UpdatePhase.VERIFYING -> "Verifying"
    UpdatePhase.READY -> "Ready to install"
    UpdatePhase.INSTALLING -> "Installing"
    UpdatePhase.MIGRATION -> "New app version"
    UpdatePhase.ERROR -> "Update failed"
}

@Composable
private fun UpdateAction(model: TandemModel, update: UpdateState) {
    when (update.phase) {
        UpdatePhase.DOWNLOADING, UpdatePhase.VERIFYING ->
            UpdateProgress(update.progress, verifying = update.phase == UpdatePhase.VERIFYING)
        UpdatePhase.READY -> PrimaryButton("Install", model::installUpdate, Modifier.fillMaxWidth())
        UpdatePhase.INSTALLING -> WpText("Finish in the Android installer.", WpType.Sub, Wp.SecondaryLabel)
        UpdatePhase.ERROR -> PrimaryButton(
            text = "Try again",
            onClick = if (update.available != null) model::downloadUpdate else model::checkForUpdates,
            modifier = Modifier.fillMaxWidth(),
        )
        UpdatePhase.AVAILABLE -> PrimaryButton("Download", model::downloadUpdate, Modifier.fillMaxWidth())
        UpdatePhase.MIGRATION -> PrimaryButton("Open download page", model::openUpdatePage, Modifier.fillMaxWidth())
        UpdatePhase.CHECKING, UpdatePhase.UP_TO_DATE, UpdatePhase.IDLE -> Unit
    }
}

@Composable
private fun UpdateProgress(progress: Float, verifying: Boolean) {
    val fraction = progress.coerceIn(0f, 1f)
    Column(
        Modifier.fillMaxWidth().heightIn(min = 50.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            WpText(
                if (verifying) "Checking the download…" else "Download progress",
                WpType.SubMedium,
                modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (!verifying) {
                Spacer(Modifier.width(8.dp))
                WpText(
                    "${(fraction * 100).toInt()}%",
                    WpType.Sub.copy(fontFeatureSettings = "tnum"),
                    Wp.SecondaryLabel,
                )
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(CircleShape)
                .background(Wp.Tertiary)
                .progressSemantics(fraction),
        ) {
            Box(
                Modifier.fillMaxWidth(fraction).height(4.dp).clip(CircleShape).background(Wp.Accent),
            )
        }
    }
}
