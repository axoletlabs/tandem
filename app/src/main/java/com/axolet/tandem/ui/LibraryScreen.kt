@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.axolet.tandem.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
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
 * The title stays in reach while the shelf, its source, and its filters share one scroll.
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

    val compact = LocalTandemLayout.current.short
    val actionsFor = state.libraryActionsFor?.let { id -> state.library.firstOrNull { it.id == id } }
    val backToLibrary: (() -> Unit)? = if (actionsFor != null) ({ model.showLibraryActions(null) }) else null
    WpSheet(onDismiss = onDismiss, onBackToParent = backToLibrary) { sheet ->
        if (actionsFor != null) {
            LibraryActionsBody(
                item = actionsFor,
                watched = actionsFor.isWatched(state.watched),
                sheet = sheet,
                onBack = { model.showLibraryActions(null) },
                onOpen = { model.openMedia(actionsFor) },
                onRemove = { model.removeFromLibrary(actionsFor) },
            )
            return@WpSheet
        }
        SheetTitleRow("Library", onDismiss = sheet::close)
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 104.dp),
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
            contentPadding = PaddingValues(horizontal = WpMetrics.ScreenMargin, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "library-controls", span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 10.dp)) {
                    if (!compact) WpText(subtitle(state), WpType.Sub, Wp.SecondaryLabel)
                    SourceBanner(state, compact = compact, onOpenAccount = { sheet.closeThen { model.showAccount(true) } })
                    Segmented(
                        options = listOf("All", "Movies", "Series", "Watched"),
                        selected = filter.ordinal,
                        onSelect = { filter = LibraryFilter.entries[it] },
                    )
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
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
                        IconButtonPlain(
                            icon = WpIcons.Sort,
                            contentDescription = if (sort == LibrarySort.RECENT) "Sort by title" else "Sort by recent",
                            tint = Wp.Accent,
                            onClick = { sort = if (sort == LibrarySort.RECENT) LibrarySort.TITLE else LibrarySort.RECENT },
                            size = WpMetrics.MinTouch,
                            glyph = 18.dp,
                        )
                        WpText(if (sort == LibrarySort.RECENT) "Recent" else "A–Z", WpType.SubMedium, Wp.SecondaryLabel)
                    }
                }
            }
            if (state.library.isEmpty()) {
                item(key = "library-empty", span = { GridItemSpan(maxLineSpan) }) {
                    StateMessage(
                        message = if (state.settings.librarySource == LibrarySource.STREMIO) {
                            "Nothing on the Stremio shelf yet. Add a title from any Stremio app and sync."
                        } else {
                            "Your library is empty. Tap the bookmark on any title to save it here."
                        },
                        actionLabel = "Browse Discover",
                        onAction = { sheet.closeThen { model.selectTab(AppTab.DISCOVER) } },
                    )
                }
            } else if (visible.isEmpty()) {
                item(key = "library-filter-empty", span = { GridItemSpan(maxLineSpan) }) {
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
                }
            } else {
                items(visible, key = { "title|${it.id}" }) { item ->
                    LibraryCell(
                        item = item,
                        watched = item.isWatched(state.watched),
                        onClick = { sheet.closeThen { model.openMedia(item) } },
                        onLongClick = { model.showLibraryActions(item.id) },
                    )
                }
            }
        }

    }
}

/** Full-screen Library surface for TV mode, beside the left rail with a 5-column D-pad grid. */
@Composable
internal fun TvLibraryScreen(model: TandemModel, state: UiState) {
    var filter by rememberSaveable { mutableStateOf(LibraryFilter.ALL) }
    var sort by rememberSaveable { mutableStateOf(LibrarySort.RECENT) }
    val layout = LocalTandemLayout.current
    val bridge = LocalTvFocusBridge.current
    val gridState = rememberLazyGridState()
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
    // Whatever had the ring while the screen opened, the first poster takes it with the title
    // row in view: landing on the first cell always shows the whole header again. The grid's
    // own scroll for the newly focused cell lands a few frames later, so this waits it out on
    // the main thread's clock rather than the composition's.
    val scope = rememberCoroutineScope()
    var firstCellFocusTick by remember { mutableIntStateOf(0) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    LaunchedEffect(firstCellFocusTick) {
        if (firstCellFocusTick == 0) return@LaunchedEffect
        mainHandler.postDelayed({
            if (firstCellFocusTick > 0) scope.launch { gridState.scrollToItem(0) }
        }, 200)
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 128.dp),
        state = gridState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = layout.contentGutter,
            end = layout.screenGutter,
            top = layout.overscanVertical,
            bottom = 40.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        item(key = "tv-library-header", span = { GridItemSpan(maxLineSpan) }) {
            // Title, shelf size and sort share one line so the first poster row stays on screen.
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    Modifier.heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    WpText("Library", WpType.LargeTitle, Wp.Label, maxLines = 1)
                    WpText(subtitle(state), WpType.Sub, Wp.SecondaryLabel, Modifier.weight(1f), maxLines = 1)
                    Row(
                        Modifier
                            .heightIn(min = 44.dp)
                            .tvFocus(shape = WpButtonShape, scale = 1.04f, focusedBackground = Wp.Raised)
                            .clip(WpButtonShape)
                            .background(Wp.Group)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                            ) {
                                sort = if (sort == LibrarySort.RECENT) LibrarySort.TITLE else LibrarySort.RECENT
                            }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(WpIcons.Sort, contentDescription = null, tint = Wp.Accent, modifier = Modifier.size(20.dp))
                        WpText(if (sort == LibrarySort.RECENT) "Sort: Recent" else "Sort: A–Z", WpType.SubMedium, Wp.Label)
                    }
                }
                SourceBanner(
                    state,
                    compact = true,
                    onOpenAccount = { model.showAccount(true) },
                    modifier = Modifier.tvLeftToRail(),
                )
                Segmented(
                    options = listOf("All", "Movies", "Series", "Watched"),
                    selected = filter.ordinal,
                    onSelect = { filter = LibraryFilter.entries[it] },
                    modifier = Modifier
                        .widthIn(max = 540.dp)
                        .fillMaxWidth()
                        .then(if (visible.isEmpty() && bridge != null) Modifier.focusRequester(bridge.contentFocus) else Modifier),
                    accent = true,
                )
            }
        }
        if (state.library.isEmpty()) {
            item(key = "tv-library-empty", span = { GridItemSpan(maxLineSpan) }) {
                StateMessage(
                    message = if (state.settings.librarySource == LibrarySource.STREMIO) {
                        "Nothing on the Stremio shelf yet. Add a title from any Stremio app and sync."
                    } else {
                        "Your library is empty. Open any title and bookmark it to save it here."
                    },
                    actionLabel = "Browse Discover",
                    onAction = { model.selectTab(AppTab.DISCOVER) },
                )
            }
        } else if (visible.isEmpty()) {
            item(key = "tv-library-filter-empty", span = { GridItemSpan(maxLineSpan) }) {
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
            }
        } else {
            itemsIndexed(visible, key = { _, item -> "title|${item.id}" }) { index, item ->
                LibraryCell(
                    item = item,
                    watched = item.isWatched(state.watched),
                    onClick = { model.openMedia(item) },
                    onLongClick = {},
                    modifier = Modifier
                        .tvLeftToRail(enabled = index == 0)
                        .then(
                            if (index == 0) {
                                Modifier
                                    .onFocusChanged { if (it.isFocused) firstCellFocusTick++ }
                                    .then(if (bridge != null) Modifier.focusRequester(bridge.contentFocus) else Modifier)
                            } else {
                                Modifier
                            },
                        ),
                )
            }
        }
    }
}

/** One shelf cell: art, title, and a small watched mark. Long press opens the action sheet. */
@Composable
private fun LibraryCell(
    item: MediaItem,
    watched: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = rememberHaptics()
    val tv = LocalTandemLayout.current.tv
    var focused by remember { mutableStateOf(false) }
    val focusScale by animateFloatAsState(
        targetValue = if (tv && focused) 1.07f else 1f,
        animationSpec = tween(durationMillis = 100),
        label = "library-cell-focus",
    )
    Column(
        modifier
            .then(
                if (tv) {
                    Modifier
                        .zIndex(if (focused) 1f else 0f)
                        .graphicsLayer {
                            scaleX = focusScale
                            scaleY = focusScale
                        }
                        .onFocusChanged { focused = it.isFocused }
                        .clickable(interactionSource = interaction, indication = null) { onClick() }
                } else {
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
                        )
                },
            ),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .then(
                    if (tv && focused) {
                        Modifier.drawWithContent {
                            drawContent()
                            drawTvFocusRing(WpPosterShape)
                        }
                    } else {
                        Modifier
                    },
                ),
        ) {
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
            if (pressed && !tv) {
                Box(Modifier.matchParentSize().clip(WpPosterShape).background(Wp.Scrim))
            }
        }
        Spacer(Modifier.height(if (tv) 9.dp else 7.dp))
        WpText(item.name, WpType.Micro, if (tv && !focused) Wp.SecondaryLabel else Wp.Label, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
private fun SourceBanner(
    state: UiState,
    compact: Boolean,
    onOpenAccount: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val onAccount = state.settings.librarySource == LibrarySource.STREMIO
    val signedIn = state.account != null
    val tv = LocalTandemLayout.current.tv
    Row(
        modifier
            .fillMaxWidth()
            .tvFocus(shape = WpGroupShape, insetRing = true, focusedBackground = Wp.Raised)
            .clip(WpGroupShape)
            .background(Wp.Group)
            .clickableNoRipple(onOpenAccount)
            .padding(horizontal = if (tv) 18.dp else 14.dp, vertical = if (compact) 6.dp else if (tv) 14.dp else 12.dp),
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
            if (!compact || state.sync.busy) {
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
        }
        WpText(if (signedIn) "Change" else "Sign in", WpType.SubMedium, Wp.Accent)
    }
}

/** Poster actions: open, or drop the title from the shelf. */
@Composable
private fun ColumnScope.LibraryActionsBody(
    item: MediaItem,
    watched: Boolean,
    sheet: SheetDismiss,
    onBack: () -> Unit,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
) {
    SheetTitleRow(item.name, onDismiss = sheet::close, onBack = onBack)
    SheetScrollBody {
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
            GroupRow(onClick = { sheet.closeThen(onOpen) }) {
                Icon(WpIcons.Play, contentDescription = null, tint = Wp.Accent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(12.dp))
                WpText("Open", WpType.Body, Wp.Accent, Modifier.weight(1f))
            }
            GroupDivider()
            GroupRow(onClick = {
                onRemove()
                onBack()
            }) {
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
