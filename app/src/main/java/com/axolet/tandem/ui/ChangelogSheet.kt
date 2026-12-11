package com.axolet.tandem.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.axolet.tandem.update.ChangelogRelease
import com.axolet.tandem.update.UpdateNote
import com.axolet.tandem.update.changelogHistory
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ChangelogSheet(onDismiss: () -> Unit) {
    val assets = LocalContext.current.assets
    val history by produceState<List<ChangelogRelease>?>(null, assets) {
        value = withContext(Dispatchers.IO) {
            try {
                assets.open("CHANGELOG.md").bufferedReader().use { changelogHistory(it.readText()) }
            } catch (_: IOException) {
                emptyList()
            }
        }
    }
    val historyScroll = rememberLazyListState()
    var selected by rememberSaveable { mutableStateOf<Int?>(null) }
    val releases = history
    val earlier = releases?.drop(1).orEmpty()
    val current = selected?.let(earlier::getOrNull)
    val onBack: (() -> Unit)? = if (current != null) ({ selected = null }) else null

    WpSheet(onDismiss = onDismiss, onBackToParent = onBack) { sheet ->
        Column(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 520.dp).fillMaxWidth()) {
            SheetTitleRow("Release notes", onDismiss = sheet::close, onBack = onBack)
            if (current == null) {
                LazyColumn(
                    modifier = Modifier.weight(1f, fill = false).navigationBarsPadding(),
                    state = historyScroll,
                    contentPadding = PaddingValues(horizontal = WpMetrics.ScreenMargin, vertical = 16.dp),
                ) {
                    item {
                        when {
                            releases == null -> Spinner(size = 20.dp)
                            releases.isEmpty() -> WpText("Release notes are unavailable.", WpType.Sub, Wp.SecondaryLabel)
                            else -> ReleasePage(releases.first())
                        }
                    }
                    if (earlier.isNotEmpty()) {
                        item {
                            WpText(
                                "Earlier releases",
                                WpType.Sub,
                                Wp.SecondaryLabel,
                                Modifier.padding(start = 16.dp, top = 24.dp, bottom = 8.dp).semantics { heading() },
                            )
                        }
                        itemsIndexed(earlier) { index, release ->
                            ArchiveRow(release, index == 0, index == earlier.lastIndex) { selected = index }
                        }
                    }
                }
            } else {
                key(selected) {
                    SheetScrollBody(
                        Modifier.navigationBarsPadding().padding(horizontal = WpMetrics.ScreenMargin, vertical = 16.dp),
                    ) {
                        ReleasePage(current)
                    }
                }
            }
        }
    }
}

private val ChangelogRelease.label: String
    get() = if (product.equals("Tandem", ignoreCase = true)) "Version $version" else "$product $version"

@Composable
private fun ReleasePage(release: ChangelogRelease) {
    WpText(release.label, WpType.LargeTitle, modifier = Modifier.semantics { heading() })
    Spacer(Modifier.height(12.dp))
    if (release.notes.isEmpty()) {
        WpText("No notes for this release.", WpType.Sub, Wp.SecondaryLabel)
    } else {
        ReleaseNoteCard(release.notes)
    }
}

@Composable
private fun ArchiveRow(release: ChangelogRelease, first: Boolean, last: Boolean, onClick: () -> Unit) {
    val top = if (first) WpMetrics.GroupCorner else 0.dp
    val bottom = if (last) WpMetrics.GroupCorner else 0.dp
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(top, top, bottom, bottom)).background(Wp.Group),
    ) {
        if (!first) GroupDivider()
        GroupRow(onClick = onClick) {
            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                WpText(release.label, WpType.Body)
                release.notes.firstOrNull()?.let { note ->
                    WpText(note.text, WpType.Micro, Wp.SecondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.width(12.dp))
            Icon(WpIcons.ChevronRight, contentDescription = null, tint = Wp.SecondaryLabel, modifier = Modifier.size(16.dp))
        }
    }
}

/** The lead change gets the first read, with the remaining notes sharing its card. */
@Composable
internal fun ReleaseNoteCard(notes: List<UpdateNote>) {
    val lead = notes.firstOrNull() ?: return
    Column(Modifier.fillMaxWidth().clip(WpGroupShape).background(Wp.Group)) {
        WpText(lead.text, WpType.Title, modifier = Modifier.padding(16.dp))
        notes.drop(1).forEach { note ->
            GroupDivider()
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                if (note.bulleted) {
                    Box(Modifier.padding(top = 8.dp).size(4.dp).background(Wp.SecondaryLabel, CircleShape))
                    Spacer(Modifier.width(8.dp))
                }
                WpText(note.text, WpType.Sub, modifier = Modifier.weight(1f))
            }
        }
    }
}
