package com.axolet.tandem.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.axolet.tandem.data.ReleaseInfo
import com.axolet.tandem.data.SourceEntry

/**
 * Source picker. Loads through [TandemModel.showSources] with visible loading, error and
 * retry states; picking a source hands it to the model. The list is filtered by a single row of
 * chips built from the values the current results actually contain.
 *
 * Every stream arrives already parsed in [UiState.sourceEntries]: the picker only filters and
 * renders, so opening it never runs a few thousand regexes on the main thread.
 */
@Composable
fun SourceSheet(model: TandemModel, state: UiState) {
    if (!state.sourceSheet) return
    val entries = state.sourceEntries
    var filter by remember(entries) { mutableStateOf(SourceFilter()) }
    val visible = remember(entries, filter) { entries.filter { filter.matches(it.info) } }
    val tv = LocalTandemLayout.current.tv
    val firstSourceFocus = remember { FocusRequester() }

    WpSheet(onDismiss = model::dismissSources, modal = !state.playback.visible) { sheet ->
        // Inside the dialog: its own window is the one whose first focus pass must be outlasted.
        val requestTvFocus = rememberTvFocusRequester()
        LaunchedEffect(tv, state.loadingSources, visible.firstOrNull()?.key) {
            if (tv && !state.loadingSources && visible.isNotEmpty()) {
                requestTvFocus(firstSourceFocus, null)
            }
        }
        when {
            state.loadingSources -> {
                SheetTitleRow("Sources", onDismiss = sheet::close)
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
            state.sourceError != null || entries.isEmpty() -> {
                val error = state.sourceError
                SheetScrollBody {
                    SourcesUnavailable(
                        heading = if (error == null) "No sources found" else "Couldn’t load sources",
                        message = error ?: noSourcesMessage(state.selectedEpisode != null),
                        action = "Try again",
                        onAction = model::showSources,
                        onDismiss = sheet::close,
                    )
                }
            }
            else -> {
                SheetTitleRow("Sources", onDismiss = sheet::close)
                FilterRow(entries, filter, onChange = { filter = it })
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f, fill = false),
                    contentPadding = PaddingValues(bottom = 4.dp),
                ) {
                    if (visible.isEmpty()) {
                        item {
                            WpText(
                                "No source matches these filters.",
                                WpType.Sub,
                                Wp.SecondaryLabel,
                                Modifier.fillMaxWidth().padding(vertical = 22.dp),
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                    itemsIndexed(visible, key = { _, entry -> entry.key }) { index, entry ->
                        if (index > 0) GroupDivider()
                        SourceRow(
                            entry,
                            modifier = Modifier
                                .then(if (index == 0 && tv) Modifier.focusRequester(firstSourceFocus) else Modifier)
                                .testTag("source-row-$index"),
                            onClick = {
                                sheet.close { model.play(entry.source) }
                            },
                        )
                    }
                }
            }
        }
        Spacer(Modifier.navigationBarsPadding().height(10.dp))
    }
}

internal fun noSourcesMessage(isEpisode: Boolean): String =
    if (isEpisode) "No streams are available for this episode right now."
    else "No streams are available for this title right now."

@Composable
internal fun SourcesUnavailable(
    heading: String,
    message: String,
    action: String,
    onAction: () -> Unit,
    onDismiss: (() -> Unit)? = null,
) {
    Column(
        Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = WpMetrics.GroupTextInset, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            WpText(heading, WpType.RailTitle, modifier = Modifier.semantics { heading() }, textAlign = TextAlign.Center)
            WpText(message, WpType.Sub, Wp.SecondaryLabel, textAlign = TextAlign.Center)
        }
        InsetGroup {
            GroupRow(onClick = onAction, modifier = Modifier.semantics { role = Role.Button }) {
                WpText(action, WpType.Title, Wp.Accent, Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            }
            if (onDismiss != null) {
                GroupDivider(indent = 0.dp)
                GroupRow(onClick = onDismiss, modifier = Modifier.semantics { role = Role.Button }) {
                    WpText("Done", WpType.Body, Wp.Label, Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                }
            }
        }
    }
}

// -- filters --------------------------------------------------------------------------

internal data class SourceFilter(
    val quality: String? = null,
    val hdr: Boolean = false,
    val language: String? = null,
    val source: String? = null,
) {
    val isActive: Boolean get() = quality != null || hdr || language != null || source != null

    fun matches(info: ReleaseInfo): Boolean {
        if (quality != null && info.quality != quality) return false
        if (hdr && !info.isHdr) return false
        if (language != null && language !in info.languages) return false
        if (source != null && info.source != source) return false
        return true
    }
}

@Composable
private fun FilterRow(entries: List<SourceEntry>, filter: SourceFilter, onChange: (SourceFilter) -> Unit) {
    val qualities = remember(entries) { listOf("4K", "1080p", "720p", "480p").filter { q -> entries.any { it.info.quality == q } } }
    val languages = remember(entries) {
        listOf("Multi", "EN", "HI", "FR", "ES", "DE", "IT", "PT", "RU", "JA", "KO", "ZH", "AR")
            .filter { tag -> entries.any { tag in it.info.languages } }
            .take(4)
    }
    val sources = remember(entries) { listOf("BluRay", "WEB", "HDTV").filter { s -> entries.any { it.info.source == s } } }
    val hasHdr = remember(entries) { entries.any { it.info.isHdr } }

    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = WpMetrics.ScreenMargin, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilterChip("All", selected = !filter.isActive) { onChange(SourceFilter()) }
        qualities.forEach { quality ->
            FilterChip(quality, selected = filter.quality == quality) {
                onChange(filter.copy(quality = if (filter.quality == quality) null else quality))
            }
        }
        if (hasHdr) {
            FilterChip("HDR", selected = filter.hdr) { onChange(filter.copy(hdr = !filter.hdr)) }
        }
        languages.forEach { tag ->
            FilterChip(tag, selected = filter.language == tag) {
                onChange(filter.copy(language = if (filter.language == tag) null else tag))
            }
        }
        sources.forEach { source ->
            FilterChip(source, selected = filter.source == source) {
                onChange(filter.copy(source = if (filter.source == source) null else source))
            }
        }
        Spacer(Modifier.width(2.dp))
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun FilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val tv = LocalTandemLayout.current.tv
    val shape = RoundedCornerShape(if (tv) 22.dp else 17.dp)
    Box(
        Modifier
            .heightIn(min = if (tv) 44.dp else 34.dp)
            .tvFocus(shape = shape, scale = 1.04f, focusedBackground = Wp.PressedRaised)
            .clip(shape)
            .background(
                when {
                    selected -> Wp.Accent
                    pressed -> Wp.PressedRaised
                    else -> Wp.Group
                },
            )
            .clickableNoRipple(onClick)
            .padding(horizontal = if (tv) 18.dp else 14.dp, vertical = if (tv) 9.dp else 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        WpText(
            label,
            WpType.SubMedium,
            if (selected) Wp.OnAccent else Wp.SecondaryLabel,
            maxLines = 1,
        )
    }
}

// -- rows -----------------------------------------------------------------------------

@Composable
private fun SourceRow(entry: SourceEntry, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val source = entry.source
    val info = entry.info
    // The addon title is the release name; when an addon omits both title and filename the
    // detail line is all there is, and an empty heading would push the size to the left edge.
    val heading = remember(info) {
        listOfNotNull(info.title.ifBlank { null }, info.year)
            .joinToString(" · ")
            .ifBlank { info.detail }
            .ifBlank { source.name.lineSequence().firstOrNull()?.trim().orEmpty() }
    }
    GroupRow(onClick = onClick, modifier = modifier, pressedColor = Wp.PressedRaised) {
        Column(Modifier.weight(1f).padding(vertical = 9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                WpText(
                    heading,
                    WpType.SubMedium,
                    Wp.Label,
                    Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(10.dp))
                SourceLine(info.size ?: "—", Wp.Label, maxLines = 1)
            }
            Spacer(Modifier.height(5.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                info.quality?.let {
                    Badge(it, Wp.Accent, filled = true)
                    Spacer(Modifier.width(6.dp))
                }
                info.vision?.let {
                    Badge(it, Wp.Label)
                    Spacer(Modifier.width(6.dp))
                }
                info.languages.take(2).forEach { tag ->
                    Badge(tag, Wp.SecondaryLabel)
                    Spacer(Modifier.width(6.dp))
                }
                Spacer(Modifier.weight(1f))
                info.seeders?.let { seeds -> SourceLine(formatCount(seeds) + " seeds", Wp.SecondaryLabel) }
            }
            Spacer(Modifier.height(4.dp))
            SourceLine(
                listOfNotNull(info.audio, info.codec, info.source, info.provider)
                    .distinct()
                    .joinToString(" · ")
                    .ifBlank { source.name.split('\n').firstOrNull()?.trim().orEmpty() },
                Wp.SecondaryLabel,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun Badge(text: String, color: Color, filled: Boolean = false) {
    Box(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (filled) color else Color.Transparent)
            .padding(horizontal = if (filled) 6.dp else 0.dp, vertical = if (filled) 2.dp else 0.dp),
    ) {
        WpText(
            text,
            WpType.Caption,
            if (filled) Wp.OnAccent else color,
            maxLines = 1,
            overflow = TextOverflow.Clip,
        )
    }
}

@Composable
private fun SourceLine(text: String, color: Color, maxLines: Int = 1) {
    WpText(text, WpType.Micro, color, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

private fun formatCount(value: Int): String =
    if (value >= 1000) "%.1fk".format(value / 1000f).replace(".0k", "k") else value.toString()
