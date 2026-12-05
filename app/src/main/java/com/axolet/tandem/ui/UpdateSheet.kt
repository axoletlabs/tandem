package com.axolet.tandem.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.axolet.tandem.BuildConfig
import com.axolet.tandem.R
import com.axolet.tandem.update.UpdateNote
import com.axolet.tandem.update.UpdatePhase
import com.axolet.tandem.update.UpdateState
import com.axolet.tandem.update.updateNotes

/** Opened from both the Home notice and the Settings update row. */
@Composable
fun UpdateSheet(model: TandemModel, state: UiState, onDismiss: () -> Unit) {
    val update = state.update
    val manifest = update.available
    val changelog = manifest?.changelog.orEmpty()
    val notes = remember(changelog) { updateNotes(changelog) }

    WpSheet(onDismiss = onDismiss, modal = !state.playback.visible) { sheet ->
        Column(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 520.dp).fillMaxWidth()) {
            SheetTitleRow("Tandem update", onDismiss = sheet::close)
            Column(
                Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = WpMetrics.ScreenMargin)
                    .padding(top = 8.dp, bottom = 20.dp),
            ) {
                UpdateVersion(manifest?.versionName ?: BuildConfig.VERSION_NAME)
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
                        update.error ?: "The update couldn't be completed.",
                        WpType.Sub,
                        Wp.Red,
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                if (notes.isNotEmpty()) {
                    Spacer(Modifier.height(24.dp))
                    ReleaseNotes(notes)
                }
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = WpMetrics.ScreenMargin)
                    .navigationBarsPadding()
                    .padding(bottom = 20.dp),
            ) {
                Box(Modifier.fillMaxWidth().height(0.5.dp).background(Wp.Tertiary))
                Spacer(Modifier.height(12.dp))
                UpdateAction(model, update)
            }
        }
    }
}

@Composable
private fun UpdateVersion(version: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(56.dp)
                .clip(WpButtonShape)
                .background(colorResource(R.color.tandem_background)),
            contentAlignment = Alignment.Center,
        ) {
            // The launcher foreground includes a transparent margin for adaptive icon masks.
            Image(
                painterResource(R.drawable.tandem_foreground),
                contentDescription = null,
                modifier = Modifier.requiredSize(72.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            WpText("Tandem", WpType.RailTitle, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(2.dp))
            WpText("Version $version", WpType.Sub, Wp.SecondaryLabel)
        }
    }
}

@Composable
private fun ReleaseNotes(notes: List<UpdateNote>) {
    WpText("What's new", WpType.Title, modifier = Modifier.semantics { heading() })
    Spacer(Modifier.height(8.dp))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        notes.forEach { note ->
            Row(Modifier.fillMaxWidth()) {
                if (note.bulleted) {
                    WpText("•", WpType.Sub, Wp.SecondaryLabel, Modifier.width(16.dp).clearAndSetSemantics { })
                }
                WpText(note.text, WpType.Sub, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun UpdateAction(model: TandemModel, update: UpdateState) {
    when (update.phase) {
        UpdatePhase.DOWNLOADING, UpdatePhase.VERIFYING ->
            UpdateProgress(update.progress, verifying = update.phase == UpdatePhase.VERIFYING)
        UpdatePhase.READY -> PrimaryButton("Install", model::installUpdate, Modifier.fillMaxWidth())
        UpdatePhase.INSTALLING -> UpdateStatus("Finish in the Android installer.")
        UpdatePhase.ERROR -> PrimaryButton(
            text = "Try again",
            onClick = if (update.available != null) model::downloadUpdate else model::checkForUpdates,
            modifier = Modifier.fillMaxWidth(),
        )
        UpdatePhase.AVAILABLE -> PrimaryButton("Download", model::downloadUpdate, Modifier.fillMaxWidth())
        UpdatePhase.MIGRATION -> PrimaryButton("Open download page", model::openUpdatePage, Modifier.fillMaxWidth())
        UpdatePhase.CHECKING -> UpdateStatus("Checking for updates…", checking = true)
        UpdatePhase.UP_TO_DATE -> UpdateStatus("Tandem is up to date.")
        UpdatePhase.IDLE -> PrimaryButton("Check for updates", model::checkForUpdates, Modifier.fillMaxWidth())
    }
}

@Composable
private fun UpdateStatus(text: String, checking: Boolean = false) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 50.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (checking) Spinner(size = 16.dp)
        WpText(text, WpType.Sub, Wp.SecondaryLabel, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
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
                if (verifying) "Verifying download…" else "Downloading",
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
