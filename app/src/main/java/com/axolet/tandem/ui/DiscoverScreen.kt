@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.axolet.tandem.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.axolet.tandem.data.CatalogRail
import com.axolet.tandem.data.ContinueItem
import com.axolet.tandem.data.MediaItem
import com.axolet.tandem.data.progressKey

/** Discover skips updates for unrelated player, account and room state. */
@Immutable
internal data class DiscoverFeedState(
    val rails: List<CatalogRail>,
    val loadingHome: Boolean,
    val homeError: String?,
    val library: List<MediaItem>,
    val continueWatching: List<ContinueItem>,
    val continueDetailsOnTap: Set<String>,
    val watched: Set<String>,
    val inProgressIds: Set<String>,
    val settingsLoaded: Boolean,
)

@Composable
internal fun DiscoverScreen(
    model: TandemModel,
    state: DiscoverFeedState,
    listState: LazyListState,
    menu: DiscoverPosterMenuState,
) {
    val layout = LocalTandemLayout.current
    Column(Modifier.fillMaxSize().statusBarsPadding().semantics {
        if (menu.active != null) hideFromAccessibility()
    }) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = WpMetrics.ScreenMargin)
                .padding(top = if (layout.wide && layout.short) 8.dp else 14.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WpText("Discover", if (layout.wide && layout.short) WpType.RailTitle else WpType.LargeTitle, Wp.Label)
        }

        // The first layout only needs placeholders. Start the lazy list once the saved rows
        // can take their positions at its top.
        if (!state.settingsLoaded) {
            Column(Modifier.fillMaxSize().clipToBounds()) {
                repeat(3) { LoadingRail() }
            }
        } else {
            DiscoverFeed(model, state, listState, menu)
        }
    }
}

@Composable
private fun DiscoverFeed(model: TandemModel, state: DiscoverFeedState, listState: LazyListState, menu: DiscoverPosterMenuState) {
    val libraryIds = remember(state.library) { state.library.mapTo(HashSet()) { it.id } }
    val inProgressIds = state.inProgressIds
    val watchedKeys = state.watched
    val watchlistAction: (MediaItem) -> DiscoverMenuAction? = { item ->
        when {
            item.id in libraryIds -> DiscoverMenuAction("Remove from list", WpIcons.Trash, destructive = true) {
                model.removeFromLibrary(item)
            }
            item.id in inProgressIds -> null
            item.type == "movie" -> DiscoverMenuAction("Add to Watch Later", WpIcons.Bookmark) {
                model.addToLibrary(item)
            }
            else -> DiscoverMenuAction("Add to library", WpIcons.Plus) { model.addToLibrary(item) }
        }
    }
    // A poster marks its whole title: `id|movie` also stands for a series, which is the flag
    // Stremio keeps for the show. Single episodes keep their own mark in the detail page.
    val titleActions: (MediaItem) -> List<DiscoverMenuAction> = { item ->
        val key = progressKey(item.id, null)
        val watched = key in watchedKeys
        listOfNotNull(
            DiscoverMenuAction(
                if (watched) "Mark as unwatched" else "Mark as watched",
                if (watched) WpIcons.Xmark else WpIcons.Check
            ) { model.toggleWatched(key, item) },
            watchlistAction(item),
        )
    }
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize().testTag("discover-feed"), contentPadding = rememberTabBarPadding()) {
        if (state.continueWatching.isNotEmpty()) {
            item(key = "continue-watching") {
                ContinueRail(state.continueWatching, state.continueDetailsOnTap, model, titleActions, menu)
            }
        }
        if (state.library.isNotEmpty()) {
            item(key = "library") {
                LibraryRail(state.library, model, titleActions, menu)
            }
        }
        if (state.rails.isEmpty() && state.loadingHome) {
            items(3, key = { "loading-rail-$it" }) { LoadingRail() }
        } else {
            items(state.rails, key = { it.key }) { rail ->
                RailSection(rail, model, titleActions, menu)
            }
        }
        if (state.rails.isEmpty() && !state.loadingHome) {
            item {
                val error = state.homeError
                if (error != null) {
                    StateMessage(message = error, actionLabel = "Try again", onAction = model::refreshHome)
                } else {
                    StateMessage(message = "Nothing in this category yet. Pull the catalog again in a moment.")
                }
            }
        }
    }
}

/** Resume rail: the film still has a position, and the bar shows how far it got. */
@Composable
private fun ContinueRail(
    entries: List<ContinueItem>,
    detailsOnTap: Set<String>,
    model: TandemModel,
    titleActions: (MediaItem) -> List<DiscoverMenuAction>,
    menu: DiscoverPosterMenuState,
) {
    val layout = LocalTandemLayout.current
    val gap = 12.dp
    Column(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = if (layout.wide) 8.dp else 4.dp)) {
        SectionTitle("Continue watching", Modifier.padding(bottom = 10.dp))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val available = (maxWidth - WpMetrics.ScreenMargin * 2f).coerceAtLeast(0.dp)
            val columns = minOf((available / 236.dp).toInt().coerceIn(2, 4), entries.size.coerceAtLeast(2))
            val tileWidth = if (layout.wide) ((available - gap * (columns - 1)) / columns).coerceIn(184.dp, 338.dp) else null
            LazyRow(
                contentPadding = PaddingValues(horizontal = WpMetrics.ScreenMargin),
                horizontalArrangement = Arrangement.spacedBy(gap),
            ) {
                items(entries, key = { it.item.id }) { entry ->
                    DiscoverPoster(
                        item = entry.item,
                        resume = entry,
                        tileWidth = tileWidth,
                        menu = menu,
                        onOpen = { model.openContinue(entry) },
                        openLabel = if (entry.item.id in detailsOnTap) "View details" else "Resume",
                    ) {
                        buildList {
                            add(DiscoverMenuAction("Resume", WpIcons.Play) { model.resumeContinue(entry) })
                            add(DiscoverMenuAction("View details", WpIcons.Info) { model.openContinueDetails(entry) })
                            addAll(titleActions(entry.item))
                            add(DiscoverMenuAction("Remove", WpIcons.Xmark, destructive = true) {
                                model.removeFromContinueWatching(entry.key)
                            })
                        }
                    }
                }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun DiscoverPoster(
    item: MediaItem,
    onOpen: () -> Unit,
    menu: DiscoverPosterMenuState,
    resume: ContinueItem? = null,
    tileWidth: Dp? = null,
    openLabel: String = "View details",
    menuActions: () -> List<DiscoverMenuAction>,
) {
    val anchor = remember { DiscoverPosterAnchor() }
    DisposableEffect(anchor, menu) {
        onDispose { if (menu.active?.anchor === anchor) menu.active = null }
    }
    val haptics = rememberHaptics()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Column(
        Modifier
            .width(tileWidth ?: LocalTandemLayout.current.catalogPosterWidth)
            .pressScale(pressed, minScale = 0.97f)
            .onGloballyPositioned { anchor.coordinates = it }
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClickLabel = openLabel,
                onLongClickLabel = "Show actions",
                onLongClick = {
                    val coordinates = anchor.coordinates
                    if (menu.active == null && coordinates != null && coordinates.isAttached) {
                        val bounds = coordinates.boundsInRoot()
                        if (!bounds.isEmpty) {
                            haptics.confirm()
                            menu.active = DiscoverPosterSelection(item.name, anchor, coordinates.positionInRoot(), bounds, menuActions())
                        }
                    }
                },
                onClick = {
                    if (menu.active == null) {
                        haptics.tap()
                        onOpen()
                    }
                },
            )
            .semantics {
                if (resume != null) stateDescription = "${(resume.fraction * 100).toInt()} percent watched"
            }
            .drawWithContent {
                if (menu.active?.anchor === anchor) {
                    menu.layer.record { this@drawWithContent.drawContent() }
                } else {
                    drawContent()
                }
            },
    ) {
        if (resume != null && tileWidth != null) {
            ResumeTile(resume)
        } else {
            DiscoverArtwork(item.poster, resume?.fraction, contentDescription = item.name.takeIf { resume == null })
            Spacer(Modifier.height(7.dp))
            WpText(item.name, WpType.Micro, Wp.Label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            resume?.episode?.let { episode ->
                WpText("S${episode.season} E${episode.episode}", WpType.Micro, Wp.SecondaryLabel, maxLines = 1)
            }
        }
    }
}

@Composable
private fun ResumeTile(entry: ContinueItem) {
    val compact = LocalTandemLayout.current.short
    Row(
        Modifier.fillMaxWidth().clip(WpGroupShape).background(Wp.Group).padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val posterWidth = if (compact) 48.dp else 58.dp
        Poster(
            entry.item.poster,
            Modifier.size(posterWidth, posterWidth * 1.5f).clearAndSetSemantics { },
            fadeIn = false,
        )
        Column(Modifier.weight(1f).padding(end = 4.dp)) {
            WpText(entry.item.name, WpType.SubMedium, Wp.Label, maxLines = 2, overflow = TextOverflow.Ellipsis)
            entry.episode?.let { episode ->
                WpText("S${episode.season} E${episode.episode}", WpType.Micro, Wp.SecondaryLabel, maxLines = 1)
            }
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(Wp.Tertiary)) {
                Box(Modifier.fillMaxWidth(entry.fraction.coerceIn(0f, 1f)).height(3.dp).background(Wp.Accent))
            }
        }
    }
}

@Composable
internal fun DiscoverArtwork(
    poster: String?,
    progress: Float?,
    contentDescription: String? = null,
) {
    val artworkSemantics = if (contentDescription == null) Modifier.clearAndSetSemantics { } else Modifier
    Poster(
        poster,
        Modifier.fillMaxWidth().aspectRatio(2f / 3f).then(artworkSemantics),
        contentDescription = contentDescription,
        fadeIn = false,
        progress = progress,
    )
}

/** Titles the owner saved on this phone; the rail previews them and "See all" opens the shelf. */
@Composable
private fun LibraryRail(
    items: List<MediaItem>,
    model: TandemModel,
    titleActions: (MediaItem) -> List<DiscoverMenuAction>,
    menu: DiscoverPosterMenuState,
) {
    Column(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = WpMetrics.ScreenMargin)
                .padding(bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WpText("Your library", WpType.RailTitle, Wp.Label, Modifier.weight(1f))
            Box(
                Modifier
                    .heightIn(min = 30.dp)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        model.openLibrary()
                    }
                    .padding(start = 12.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                WpText("See all", WpType.SubMedium, Wp.Accent)
            }
        }
        BrowsePosters(items, model, titleActions, menu)
    }
}

/** One unboxed catalog rail: heading, horizontal posters, quiet failure text. */
@Composable
private fun RailSection(
    rail: CatalogRail,
    model: TandemModel,
    titleActions: (MediaItem) -> List<DiscoverMenuAction>,
    menu: DiscoverPosterMenuState,
) {
    Column(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp)) {
        SectionTitle(rail.title, Modifier.padding(bottom = 10.dp))
        if (rail.loading) {
            LoadingPosters()
        } else if (rail.items.isEmpty()) {
            WpText(
                rail.error ?: "No items right now.",
                WpType.Sub,
                Wp.SecondaryLabel,
                Modifier
                    .padding(horizontal = WpMetrics.ScreenMargin)
                    .padding(top = 2.dp, bottom = 4.dp),
            )
            Box(
                Modifier
                    .heightIn(min = WpMetrics.MinTouch)
                    .padding(horizontal = WpMetrics.ScreenMargin)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = model::refreshHome,
                    ),
            ) {
                WpText("Try again", WpType.SubMedium, Wp.Accent)
            }
        } else {
            BrowsePosters(rail.items, model, titleActions, menu)
        }
    }
}

@Composable
private fun BrowsePosters(
    titles: List<MediaItem>,
    model: TandemModel,
    titleActions: (MediaItem) -> List<DiscoverMenuAction>,
    menu: DiscoverPosterMenuState,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = WpMetrics.ScreenMargin),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(titles, key = { it.id }) { item ->
            val onOpen = { model.openMedia(item) }
            DiscoverPoster(item = item, onOpen = onOpen, menu = menu) {
                listOf(DiscoverMenuAction("View details", WpIcons.Info, run = onOpen)) + titleActions(item)
            }
        }
    }
}

@Composable
private fun LoadingRail() {
    Column(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp)) {
        Box(
            Modifier
                .padding(horizontal = WpMetrics.ScreenMargin, vertical = 5.dp)
                .size(150.dp, 27.dp)
                .background(Wp.Group, WpGroupShape),
        )
        LoadingPosters()
    }
}

@Composable
private fun LoadingPosters() {
    val titleHeight = with(LocalDensity.current) { WpType.Micro.lineHeight.toDp() }
    val posterWidth = LocalTandemLayout.current.catalogPosterWidth
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clearAndSetSemantics { }
            .clipToBounds()
            .wrapContentWidth(Alignment.Start, unbounded = true)
            .padding(start = WpMetrics.ScreenMargin, bottom = 7.dp + titleHeight),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        repeat((LocalTandemLayout.current.width / (posterWidth + 12.dp)).toInt() + 1) {
            Box(Modifier.size(posterWidth, posterWidth * 1.5f).background(Wp.Group, WpPosterShape))
        }
    }
}
