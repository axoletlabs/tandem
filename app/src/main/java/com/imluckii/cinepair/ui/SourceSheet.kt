package com.imluckii.cinepair.ui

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.imluckii.cinepair.data.StreamOption

/**
 * Source picker. Loads through [CinepairModel.showSources] with visible loading, error and
 * retry states; picking a source hands it to the model.
 */
@Composable
fun SourceSheet(model: CinepairModel, state: UiState) {
    if (!state.sourceSheet) return
    val maxListHeight = LocalConfiguration.current.screenHeightDp.dp * 0.72f
    WpSheet(onDismiss = model::dismissSources) {
        WpText("Sources", WpType.Title, Wp.Label, Modifier.fillMaxWidth().padding(vertical = 8.dp), textAlign = TextAlign.Center)
        when {
            state.loadingSources -> {
                Box(
                    Modifier.fillMaxWidth().heightIn(min = 76.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Spinner(size = 18.dp)
                        Spacer(Modifier.width(10.dp))
                        WpText("Looking for sources…", WpType.Sub, Wp.SecondaryLabel)
                    }
                }
            }
            state.sourceError != null -> {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = WpMetrics.ScreenMargin),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Spacer(Modifier.height(8.dp))
                    WpText(state.sourceError ?: "Couldn't load sources.", WpType.Sub, Wp.SecondaryLabel, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(4.dp))
                    Box(
                        Modifier.heightIn(min = WpMetrics.MinTouch),
                        contentAlignment = Alignment.Center,
                    ) {
                        WpText("Try again", WpType.Title, Wp.Accent, Modifier.clickableNoRipple(model::showSources))
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
            state.sources.isEmpty() -> {
                StateMessage(
                    message = "No sources found for this title.",
                    actionLabel = "Try again",
                    onAction = model::showSources,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            else -> {
                LazyColumn(Modifier.heightIn(max = maxListHeight), contentPadding = PaddingValues(bottom = 4.dp)) {
                    itemsIndexed(state.sources, key = { _, source -> "${source.infoHash ?: source.url ?: source.name}-${source.fileIdx ?: -1}" }) { index, source ->
                        if (index > 0) GroupDivider()
                        SourceRow(source, onClick = { model.play(source) })
                    }
                }
            }
        }
        Spacer(Modifier.navigationBarsPadding().height(10.dp))
    }
}

@Composable
private fun SourceRow(source: StreamOption, onClick: () -> Unit) {
    // Live Torrentio names look like "Torrentio\n1080p": provider on line one, quality after.
    val nameLines = source.name.split('\n').map { it.trim() }.filter { it.isNotBlank() }.distinct()
    val provider = nameLines.firstOrNull() ?: "Source"
    val quality = nameLines.drop(1).joinToString(" ").ifBlank { null }

    // Titles carry the file name, then meta lines (seeds, size, provider) worth keeping quiet.
    val titleLines = source.title.split('\n').map { it.trim() }.filter { it.isNotBlank() }.distinct()
    val fileLine = titleLines.firstOrNull().orEmpty()
    val metaLine = titleLines.drop(1).joinToString("  ·  ")
        .ifBlank { source.description?.trim().orEmpty() }
        .stripTorrentioGlyphs()

    GroupRow(onClick = onClick, pressedColor = Wp.PressedRaised) {
        Column(Modifier.weight(1f).padding(vertical = 9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                WpText(provider, WpType.Body, Wp.Label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (quality != null) {
                    Spacer(Modifier.width(10.dp))
                    WpText(quality, WpType.SubMedium, Wp.Accent, maxLines = 1)
                }
            }
            if (fileLine.isNotBlank() && fileLine != provider && fileLine != quality) {
                WpText(
                    fileLine,
                    WpType.Micro,
                    Wp.SecondaryLabel,
                    Modifier.padding(top = 2.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (metaLine.isNotBlank()) {
                WpText(
                    metaLine,
                    WpType.Micro,
                    Wp.SecondaryLabel,
                    Modifier.padding(top = 1.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Torrentio decorates meta with colour system emoji (👤 💾 ⚙️ flags) that fight the
 * monochrome type. Drop the glyphs and keep the values, separated like the rest of the app.
 */
private fun String.stripTorrentioGlyphs(): String {
    val marks = Regex("[\\u2600-\\u27BF\\uFE0F\\uD83C-\\uDBFF\\uDC00-\\uDFFF]")
    return replace(marks, " ")
        .replace(Regex("\\s+"), " ")
        .replace(Regex("\\s*[\u00b7|]\\s*"), "  ·  ")
        .replace(Regex("\\s*·\\s*·\\s*"), "  ·  ")
        .trim()
}
