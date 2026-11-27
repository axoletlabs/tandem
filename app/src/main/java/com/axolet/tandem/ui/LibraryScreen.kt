@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.axolet.tandem.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.axolet.tandem.data.MediaItem

/** How the shelf is narrowed. Watched is a filter, not a separate list. */
private enum class LibraryFilter { ALL, MOVIES, SERIES, WATCHED }

/** Shelf order. New titles land at the front of the store, so Recent is the stored order. */
private enum class LibrarySort { RECENT, TITLE }

/**
 * The library as a popup sheet, opened from Together, Discover's shelf rail and Settings. It is
 * the same chrome as the account and add-on sheets, so the tabs stay underneath and there is no
 * second kind of navigation in the app.
 *
 * The body is one column with a single scroll: the grid. Header, source banner and filters are
 * measured once and never draw over the shelf, which is the fix for the overlap the full page had.
 */
@Composable
fun LibrarySheet(model: TandemModel, state: UiState, onDismiss: () -> Unit) {
    var filter by rememberSaveable { mutableStateOf(LibraryFilter.ALL) }
    var sort by rememberSaveable { mutableStateOf(LibrarySort.RECENT) }

    val visible = remember(state.library, state.watched, filter, sort) {
        val filtered = state.library.filter { item ->
            when (filter) {
                LibraryFilter.ALL -> true
                LibraryFilter.MOVIES -> item.type != "series"
                LibraryFilter.SERIES -> item.type == "series"
                LibraryFilter.WATCHED -> item.isWatched(state.watched)
            }
        }
        when (sort) {
            LibrarySort.RECENT -> filtered
            LibrarySort.TITLE -> filtered.sortedBy { it.name.lowercase() }
        }
    }

    // The tall sheet: capped below the status bar and shorter than a full page, with the grid
    // owning the only vertical scroll inside it.
    val maxSheetHeight = LocalConfiguration.current.screenHeightDp.dp * 0.82f
    WpSheet(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().heightIn(max = maxSheetHeight)) {
            SheetTitleRow("Library", onDismiss = onDismiss)
            WpText(
                subtitle(state),
                WpType.Sub,
                Wp.SecondaryLabel,
                Modifier.padding(horizontal = WpMetrics.ScreenMargin).padding(bottom = 10.dp),
            )

            SourceBanner(state, onOpenAccount = { model.showAccount(true) })
            Spacer(Modifier.height(12.dp))

            Segmented(
                options = listOf("All", "Movies", "Series", "Watched"),
                selected = filter.ordinal,
                onSelect = { filter = LibraryFilter.entries[it] },
                modifier = Modifier.padding(horizontal = WpMetrics.ScreenMargin),
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = WpMetrics.GroupTextInset)
                    .padding(top = 10.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WpText(
                    if (visible.size == state.library.size) {
                        "${visible.size} ${if (visible.size == 1) "title" else "titles"}"
                    } else {
                        "${visible.size} of ${state.library.size}"
                    },
                    WpType.Sub,
                    Wp.SecondaryLabel,
                    Modifier.weight(1f),
                )
                Box(
                    Modifier
                        .height(30.dp)
                        .clickableNoRipple {
                            sort = if (sort == LibrarySort.RECENT) LibrarySort.TITLE else LibrarySort.RECENT
                        }
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            WpIcons.Sort,
                            contentDescription = null,
                            tint = Wp.Accent,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        WpText(
                            if (sort == LibrarySort.RECENT) "Recent" else "A–Z",
                            WpType.SubMedium,
                            Wp.Accent,
                        )
                    }
                }
            }

            if (state.library.isEmpty()) {
                StateMessage(
                    message = if (state.settings.librarySource == LibrarySource.STREMIO) {
                        "Nothing on the Stremio shelf yet. Add a title from any Stremio app and sync."
                    } else {
                        "Your library is empty. Tap the bookmark on any title to save it here."
                    },
                    actionLabel = "Browse Discover",
                    onAction = {
                        onDismiss()
                        model.selectTab(AppTab.DISCOVER)
                    },
                )
            } else if (visible.isEmpty()) {
                StateMessage(
                    message = when (filter) {
                        LibraryFilter.WATCHED -> "Nothing here is marked watched yet."
                        LibraryFilter.MOVIES -> "No films in the library yet."
                        LibraryFilter.SERIES -> "No series in the library yet."
                        LibraryFilter.ALL -> "Nothing to show."
                    },
                    actionLabel = "Show all",
                    onAction = { filter = LibraryFilter.ALL },
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 104.dp),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(
                        start = WpMetrics.ScreenMargin,
                        end = WpMetrics.ScreenMargin,
                        top = 2.dp,
                        bottom = 10.dp,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    items(visible, key = { it.id }) { item ->
                        LibraryCell(
                            item = item,
                            watched = item.isWatched(state.watched),
                            onClick = {
                                // The detail page slides in under the sheets, so the sheet goes
                                // first; leaving it up would hide the title that was just opened.
                                onDismiss()
                                model.openMedia(item)
                            },
                            onLongClick = { model.showLibraryActions(item.id) },
                        )
                    }
                }
            }
            Spacer(Modifier.navigationBarsPadding().height(10.dp))
        }
    }

    val actionsFor = state.libraryActionsFor?.let { id -> state.library.firstOrNull { it.id == id } }
    if (actionsFor != null) {
        LibraryActionsSheet(
            item = actionsFor,
            watched = actionsFor.isWatched(state.watched),
            onDismiss = { model.showLibraryActions(null) },
            onOpen = {
                model.showLibraryActions(null)
                onDismiss()
                model.openMedia(actionsFor)
            },
            onRemove = {
                model.showLibraryActions(null)
                model.removeFromLibrary(actionsFor)
            },
        )
    }
}

/** One shelf cell: art, title, and a small watched mark. Long press opens the action sheet. */
@Composable
private fun LibraryCell(
    item: MediaItem,
    watched: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = rememberHaptics()
    Column(
        Modifier
            .pressScale(pressed, minScale = 0.96f)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = {
                    haptics.tap()
                    onClick()
                },
                onLongClick = {
                    haptics.confirm()
                    onLongClick()
                },
            ),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f)) {
            Poster(item.poster, Modifier.fillMaxSize(), contentDescription = item.name)
            if (watched) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(7.dp)
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(Color(0xCC000000)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(WpIcons.Check, contentDescription = "Watched", tint = Wp.Accent, modifier = Modifier.size(13.dp))
                }
            }
            if (pressed) {
                Box(Modifier.matchParentSize().clip(WpPosterShape).background(Wp.Scrim))
            }
        }
        Spacer(Modifier.height(7.dp))
        WpText(item.name, WpType.Micro, Wp.Label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        WpText(
            listOfNotNull(
                item.releaseInfo?.substringBefore('–')?.trim()?.takeIf { it.isNotBlank() },
                if (item.type == "series") "Series" else "Film",
            ).joinToString(" · "),
            WpType.Micro,
            Wp.SecondaryLabel,
            maxLines = 1,
        )
    }
}

/**
 * The banner that names the source. It is the one place that says, in full, which library the
 * grid is showing and what a change would mean, and it is also the way back to the account.
 */
@Composable
private fun SourceBanner(state: UiState, onOpenAccount: () -> Unit) {
    val onAccount = state.settings.librarySource == LibrarySource.STREMIO
    val signedIn = state.account != null
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = WpMetrics.ScreenMargin)
            .clip(WpGroupShape)
            .background(Wp.Group)
            .clickableNoRipple(onOpenAccount)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(Wp.Accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (onAccount) WpIcons.Cloud else WpIcons.Bookmark,
                contentDescription = null,
                tint = Wp.Accent,
                modifier = Modifier.size(17.dp),
            )
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            WpText(
                when {
                    onAccount -> "Stremio account"
                    signedIn -> "This phone"
                    else -> "This phone only"
                },
                WpType.SubMedium,
                Wp.Label,
            )
            WpText(
                when {
                    onAccount && state.sync.busy -> "Syncing with Stremio…"
                    onAccount && state.sync.at > 0 -> "Synced ${relativeTime(state.sync.at)}"
                    onAccount -> "Every change reaches your account."
                    signedIn -> "Saved here. Your account is signed in but not used."
                    else -> "Saved here. Sign in to use your account library."
                },
                WpType.Micro,
                Wp.SecondaryLabel,
                Modifier.padding(top = 1.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        WpText(if (signedIn) "Change" else "Sign in", WpType.SubMedium, Wp.Accent)
    }
}

/** Poster actions: open, or drop the title from the shelf. */
@Composable
private fun LibraryActionsSheet(
    item: MediaItem,
    watched: Boolean,
    onDismiss: () -> Unit,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
) {
    WpSheet(onDismiss = onDismiss) {
        SheetTitleRow(item.name, onDismiss = onDismiss)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = WpMetrics.ScreenMargin),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Poster(item.poster, Modifier.width(58.dp).aspectRatio(2f / 3f), contentDescription = null)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                WpText(
                    listOfNotNull(
                        item.releaseInfo?.substringBefore('–')?.trim()?.takeIf { it.isNotBlank() },
                        if (item.type == "series") "Series" else "Film",
                        if (watched) "Watched" else null,
                    ).joinToString(" · "),
                    WpType.Micro,
                    Wp.SecondaryLabel,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        InsetGroup {
            GroupRow(onClick = onOpen) {
                Icon(WpIcons.Play, contentDescription = null, tint = Wp.Accent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(12.dp))
                WpText("Open", WpType.Body, Wp.Accent, Modifier.weight(1f))
            }
            GroupDivider()
            GroupRow(onClick = onRemove) {
                Icon(WpIcons.Trash, contentDescription = null, tint = Wp.Red, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(12.dp))
                WpText("Remove from library", WpType.Body, Wp.Red, Modifier.weight(1f))
            }
        }
        WpText(
            if (item.type == "series") {
                "Watched episodes and the watched mark are kept."
            } else {
                "Its watched mark and resume point are kept."
            },
            WpType.Micro,
            Wp.SecondaryLabel,
            Modifier.padding(horizontal = WpMetrics.GroupTextInset, vertical = 10.dp),
        )
        Spacer(Modifier.navigationBarsPadding().height(14.dp))
    }
}

private fun subtitle(state: UiState): String {
    val count = state.library.size
    if (count == 0) {
        return if (state.settings.librarySource == LibrarySource.STREMIO) "Your Stremio shelf" else "Saved on this phone"
    }
    val films = state.library.count { it.type != "series" }
    val series = count - films
    return buildList {
        if (films > 0) add("$films ${if (films == 1) "film" else "films"}")
        if (series > 0) add("$series ${if (series == 1) "series" else "series"}")
    }.joinToString(", ")
}

/** A library title counts as watched when the film mark or any episode mark is set. */
internal fun MediaItem.isWatched(watched: Set<String>): Boolean =
    if (type == "series") watched.any { it.startsWith("$id|") } else "$id|movie" in watched
