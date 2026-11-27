package com.axolet.tandem.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.axolet.tandem.update.UpdatePhase
import com.axolet.tandem.update.UpdateState

/**
 * The update popup: the whole story in one sheet, opened from the Home notice and from the
 * Settings update row. Version, what's new, the download with live progress, and the install
 * step. It reuses the updater's existing states rather than owning any of them.
 */
@Composable
fun UpdateSheet(model: TandemModel, state: UiState, onDismiss: () -> Unit) {
    val update = state.update
    val manifest = update.available
    WpSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth()) {
            SheetTitleRow("Software update", onDismiss = onDismiss)
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = WpMetrics.ScreenMargin)
                    .navigationBarsPadding()
                    .padding(bottom = 20.dp),
            ) {
                WpText(
                    "Tandem ${manifest?.versionName ?: "update"}",
                    WpType.RailTitle,
                    Wp.Label,
                    Modifier.padding(top = 4.dp),
                )
                Spacer(Modifier.height(4.dp))
                WpText(statusLine(update), WpType.Sub, Wp.SecondaryLabel)

                val notes = manifest?.let { updateNotes(it.versionName, it.changelog) }.orEmpty()
                if (notes.isNotBlank()) {
                    Spacer(Modifier.height(18.dp))
                    InsetGroup(header = "What's new") {
                        GroupRow(onClick = null) {
                            WpText(
                                notes,
                                WpType.Sub,
                                Wp.Label,
                                Modifier.weight(1f).padding(vertical = 10.dp),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(18.dp))
                UpdateAction(model, update)
            }
        }
    }
}

@Composable
private fun UpdateAction(model: TandemModel, update: UpdateState) {
    when (update.phase) {
        UpdatePhase.DOWNLOADING, UpdatePhase.VERIFYING -> {
            InsetGroup {
                GroupRow(onClick = null) {
                    Column(Modifier.weight(1f).padding(vertical = 14.dp)) {
                        UpdateSheetProgress(update.progress)
                        Spacer(Modifier.height(8.dp))
                        WpText(
                            if (update.phase == UpdatePhase.VERIFYING) {
                                "Checking the download…"
                            } else {
                                "Downloading · ${(update.progress * 100).toInt()}%"
                            },
                            WpType.Sub,
                            Wp.SecondaryLabel,
                        )
                    }
                }
            }
        }
        UpdatePhase.READY -> PrimaryButton(
            text = "Install",
            onClick = model::installUpdate,
            modifier = Modifier.fillMaxWidth(),
        )
        UpdatePhase.INSTALLING -> WpText(
            "Finish in the Android installer.",
            WpType.Sub,
            Wp.SecondaryLabel,
            Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
        )
        UpdatePhase.ERROR -> Column(Modifier.fillMaxWidth()) {
            update.error?.let { error ->
                WpText(error, WpType.Sub, Wp.Red, Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
            }
            PrimaryButton(
                text = "Try again",
                onClick = if (update.available != null) model::downloadUpdate else model::checkForUpdates,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        UpdatePhase.AVAILABLE -> PrimaryButton(
            text = "Download",
            onClick = model::downloadUpdate,
            modifier = Modifier.fillMaxWidth(),
        )
        UpdatePhase.CHECKING -> RowNote("Checking for updates…")
        UpdatePhase.UP_TO_DATE -> RowNote("Tandem is up to date.")
        UpdatePhase.IDLE -> PrimaryButton(
            text = "Check for updates",
            onClick = model::checkForUpdates,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun RowNote(text: String) {
    WpText(
        text,
        WpType.Sub,
        Wp.SecondaryLabel,
        Modifier.fillMaxWidth(),
        textAlign = TextAlign.Center,
    )
}

/** Sentence-case status under the version headline. */
private fun statusLine(update: UpdateState): String = when (update.phase) {
    UpdatePhase.AVAILABLE -> "A newer build is ready to download."
    UpdatePhase.DOWNLOADING -> "Downloading the update."
    UpdatePhase.VERIFYING -> "Checking the download."
    UpdatePhase.READY -> "Downloaded and checked."
    UpdatePhase.INSTALLING -> "Waiting for the Android installer."
    UpdatePhase.UP_TO_DATE -> "This is the newest build."
    UpdatePhase.CHECKING -> "Contacting tandem.axolet.com…"
    UpdatePhase.ERROR -> "The update could not be prepared."
    UpdatePhase.IDLE -> "Check when you are ready."
}

@Composable
private fun UpdateSheetProgress(progress: Float) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(4.dp)
            .clip(WpGroupShape)
            .background(Wp.Tertiary),
    ) {
        Box(
            Modifier
                .fillMaxWidth(progress.coerceIn(0.02f, 1f))
                .height(4.dp)
                .clip(WpGroupShape)
                .background(Wp.Accent),
        )
    }
}
