@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.axolet.tandem.data.CatalogRail
import com.axolet.tandem.data.ContinueItem
import com.axolet.tandem.data.MediaItem
import com.axolet.tandem.data.progressKey

/** Discover skips updates for unrelated player, account and room state. */
@Immutable
internal data class DiscoverFeedState(
    val rails: List<CatalogRail>,
    val postersEnabled: Boolean,
    val loadingHome: Boolean,
    val homeError: String?,
    val library: List<MediaItem>,
    val continueWatching: List<ContinueItem>,
    val continueDetailsOnTap: Set<String>,
    val watched: Set<String>,
    val inProgressIds: Set<String>,
    val settingsLoaded: Boolean,
)

@Immutable
internal data class DiscoverShelves(
    val posterWidth: Dp,
    val gutter: Dp,
    val posterGap: Dp,
    val sectionGap: Dp,
    val short: Boolean,
    val placeholderCount: Int,
)

internal fun discoverShelves(width: Dp, height: Dp, layout: TandemLayout): DiscoverShelves {
    if (layout.tv) {
        val gutter = 28.dp
        val gap = 20.dp
        val fullPosters = when {
            width >= 1060.dp -> 6
            width >= 720.dp -> 5
            else -> 4
        }
        val fittingWidth = (width - gutter - gap * fullPosters) / (fullPosters + 0.25f)
        val posterWidth = fittingWidth.coerceIn(128.dp, 164.dp)
        return DiscoverShelves(
            posterWidth = posterWidth,
            gutter = gutter,
            posterGap = gap,
            sectionGap = 24.dp,
            short = false,
            placeholderCount = fullPosters + 1,
        )
    }
    val wide = layout.wide
    val short = wide && layout.short
    val gutter = when {
        wide && width < 400.dp -> 12.dp
        wide && !short -> 24.dp
        else -> WpMetrics.ScreenMargin
    }
    val gap = if (wide && !short && width >= 400.dp) 16.dp else 12.dp
    val posterWidth = if (wide) {
        val fullPosters = when {
            width >= 1260.dp -> 8
            width >= 1010.dp -> 7
            width >= 765.dp -> 6
            width >= 590.dp -> 5
            else -> 4
        }
        // Keep a fraction of the next poster visible as a cue that the shelf scrolls.
        val fittingWidth = (width - gutter - gap * fullPosters) / (fullPosters + 0.25f)
        // Leave room for the next shelf header in the shorter landscape viewports.
        val heightLimit = if (short) (height * 0.38f).coerceIn(76.dp, 136.dp) else 160.dp
        fittingWidth.coerceIn(76.dp, heightLimit)
    } else {
        116.dp
    }
    return DiscoverShelves(
        posterWidth = posterWidth,
        gutter = gutter,
        posterGap = gap,
        sectionGap = if (wide && !short) 26.dp else if (short) 18.dp else 14.dp,
        short = short,
        placeholderCount = ((width - gutter) / (posterWidth + gap)).toInt().coerceIn(1, 15) + 1,
    )
}

@Composable
internal fun DiscoverScreen(
    model: TandemModel,
    state: DiscoverFeedState,
    listState: LazyListState,
    menu: DiscoverPosterMenuState,
) {
    val layout = LocalTandemLayout.current
    Column(Modifier.fillMaxSize().statusBarsPadding().semantics {
        if (!state.postersEnabled || menu.active != null) hideFromAccessibility()
    }) {
        if (!layout.wide) {
            WpText(
                "Discover",
                WpType.LargeTitle,
                Wp.Label,
                Modifier.padding(horizontal = WpMetrics.ScreenMargin).padding(top = 14.dp, bottom = 6.dp)
                    .semantics { heading() },
            )
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val shelves = discoverShelves(maxWidth, maxHeight, layout)
            val topPadding = when {
                layout.tv -> layout.overscanVertical
                layout.wide && !shelves.short -> 22.dp
                else -> 10.dp
            }
            // Keep the starting scroll position for real shelves when their placeholders go away.
            if (!state.settingsLoaded) {
                Column(
                    Modifier.fillMaxSize().clipToBounds().padding(top = topPadding),
                    verticalArrangement = Arrangement.spacedBy(shelves.sectionGap),
                ) {
                    repeat(3) { LoadingRail(shelves) }
                }
            } else {
                DiscoverFeed(model, state, listState, menu, shelves, topPadding)
            }
        }
    }
}

@Composable
private fun DiscoverFeed(
    model: TandemModel,
    state: DiscoverFeedState,
    listState: LazyListState,
    menu: DiscoverPosterMenuState,
    shelves: DiscoverShelves,
    topPadding: Dp,
) {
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
    val layout = LocalTandemLayout.current
    val firstSectionKey = when {
        state.continueWatching.isNotEmpty() -> "continue-watching"
        state.library.isNotEmpty() -> "library"
        else -> state.rails.firstOrNull { !it.loading && it.items.isNotEmpty() }?.key
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().testTag("discover-feed"),
        contentPadding = PaddingValues(
            top = topPadding,
            bottom = if (layout.tv) 40.dp else rememberTabBarPadding().calculateBottomPadding(),
        ),
        verticalArrangement = Arrangement.spacedBy(shelves.sectionGap),
    ) {
        if (state.continueWatching.isNotEmpty()) {
            item(key = "continue-watching") {
                ContinueRail(
                    state.continueWatching,
                    state.continueDetailsOnTap,
                    model,
                    titleActions,
                    menu,
                    shelves,
                    state.postersEnabled,
                    isPrimarySection = firstSectionKey == "continue-watching",
                )
            }
        }
        if (state.library.isNotEmpty()) {
            item(key = "library") {
                LibraryRail(
                    state.library,
                    model,
                    titleActions,
                    menu,
                    shelves,
                    state.postersEnabled,
                    isPrimarySection = firstSectionKey == "library",
                )
            }
        }
        if (state.rails.isEmpty() && state.loadingHome) {
            items(3, key = { "loading-rail-$it" }) { LoadingRail(shelves) }
        } else {
            items(state.rails, key = { it.key }) { rail ->
                RailSection(
                    rail,
                    model,
                    titleActions,
                    menu,
                    shelves,
                    state.postersEnabled,
                    isPrimarySection = firstSectionKey == rail.key,
                )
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
    shelves: DiscoverShelves,
    postersEnabled: Boolean,
    isPrimarySection: Boolean,
) {
    val bridge = LocalTvFocusBridge.current
    DiscoverShelf("Continue watching", shelves) {
        ShelfPosters(shelves) {
            itemsIndexed(entries, key = { _, entry -> entry.item.id }) { index, entry ->
                DiscoverPoster(
                    item = entry.item,
                    enabled = postersEnabled,
                    posterWidth = shelves.posterWidth,
                    resume = entry,
                    menu = menu,
                    onOpen = { model.openContinue(entry) },
                    openLabel = if (entry.item.id in detailsOnTap) "View details" else "Resume",
                    modifier = Modifier
                        .tvLeftToRail(enabled = index == 0)
                        .then(
                            if (isPrimarySection && index == 0 && bridge != null) {
                                Modifier.focusRequester(bridge.contentFocus)
                            } else {
                                Modifier
                            },
                        ),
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

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun DiscoverPoster(
    item: MediaItem,
    enabled: Boolean,
    onOpen: () -> Unit,
    menu: DiscoverPosterMenuState,
    posterWidth: Dp,
    resume: ContinueItem? = null,
    openLabel: String = "View details",
    modifier: Modifier = Modifier,
    menuActions: () -> List<DiscoverMenuAction>,
) {
    val anchor = remember { DiscoverPosterAnchor() }
    DisposableEffect(anchor, menu) {
        onDispose { if (menu.active?.anchor === anchor) menu.active = null }
    }
    val haptics = rememberHaptics()
    val tv = LocalTandemLayout.current.tv
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by pressScaleState(pressed && !tv, minScale = 0.97f)
    var focused by remember { mutableStateOf(false) }
    val focusScale by animateFloatAsState(
        targetValue = if (tv && focused) 1.07f else 1f,
        animationSpec = tween(durationMillis = 100),
        label = "discover-poster-focus",
    )
    Column(
        modifier
            .width(posterWidth)
            .onGloballyPositioned { anchor.coordinates = it }
            .then(if (enabled) Modifier else Modifier.clearAndSetSemantics { })
            .then(
                if (tv) {
                    Modifier
                        .zIndex(if (focused) 1f else 0f)
                        .graphicsLayer {
                            scaleX = focusScale
                            scaleY = focusScale
                        }
                        .onFocusChanged { focused = it.isFocused }
                        .clickable(
                            enabled = enabled,
                            interactionSource = interaction,
                            indication = null,
                            role = Role.Button,
                            onClickLabel = openLabel,
                        ) {
                            if (enabled) onOpen()
                        }
                } else {
                    Modifier
                        .combinedClickable(
                            enabled = enabled,
                            interactionSource = interaction,
                            indication = null,
                            role = Role.Button,
                            onClickLabel = openLabel,
                            onLongClickLabel = "Show actions",
                            onLongClick = {
                                val coordinates = anchor.coordinates
                                if (enabled && menu.active == null && coordinates != null && coordinates.isAttached) {
                                    val bounds = coordinates.boundsInRoot()
                                    if (!bounds.isEmpty) {
                                        haptics.confirm()
                                        menu.active = DiscoverPosterSelection(
                                            item.name, anchor, coordinates.positionInRoot(), bounds,
                                            coordinates.size, pressScale, menuActions(),
                                        )
                                    }
                                }
                            },
                            onClick = {
                                if (enabled && menu.active == null) {
                                    haptics.tap()
                                    onOpen()
                                }
                            },
                        )
                        .drawWithContent {
                            // Keep the anchor in layout coordinates. The overlay takes over the
                            // exact pressed transform and is the only place that draws this layer.
                            if (menu.active?.anchor === anchor) {
                                menu.layer.record { this@drawWithContent.drawContent() }
                            } else {
                                scale(pressScale) { this@drawWithContent.drawContent() }
                            }
                        }
                },
            )
            .semantics {
                if (resume != null) stateDescription = "${(resume.fraction * 100).toInt()} percent watched"
            },
    ) {
        Box(
            Modifier.then(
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
            DiscoverArtwork(item.poster, resume?.fraction, contentDescription = item.name.takeIf { resume == null })
        }
        Spacer(Modifier.height(if (tv) 9.dp else 7.dp))
        WpText(
            item.name,
            WpType.Micro,
            if (tv && !focused) Wp.SecondaryLabel else Wp.Label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        resume?.episode?.let { episode ->
            WpText("S${episode.season} E${episode.episode}", WpType.Micro, Wp.SecondaryLabel, maxLines = 1)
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
    shelves: DiscoverShelves,
    postersEnabled: Boolean,
    isPrimarySection: Boolean,
) {
    val tv = LocalTandemLayout.current.tv
    DiscoverShelf("Your library", shelves, action = {
        val interaction = remember { MutableInteractionSource() }
        val pressed by interaction.collectIsPressedAsState()
        val haptics = rememberHaptics()
        Box(
            Modifier
                .heightIn(min = if (tv) 48.dp else WpMetrics.MinTouch)
                .pressScale(pressed)
                .tvFocus(shape = WpButtonShape, scale = 1.04f, focusedBackground = Wp.Raised)
                .clip(WpButtonShape)
                .clickable(interactionSource = interaction, indication = null, role = Role.Button) {
                    haptics.tap()
                    model.openLibrary()
                }
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.CenterEnd,
        ) {
            WpText("See all", WpType.SubMedium, Wp.Accent)
        }
    }) {
        BrowsePosters(items, model, titleActions, menu, shelves, postersEnabled, isPrimarySection)
    }
}

@Composable
private fun RailSection(
    rail: CatalogRail,
    model: TandemModel,
    titleActions: (MediaItem) -> List<DiscoverMenuAction>,
    menu: DiscoverPosterMenuState,
    shelves: DiscoverShelves,
    postersEnabled: Boolean,
    isPrimarySection: Boolean,
) {
    DiscoverShelf(rail.title, shelves) {
        when {
            rail.loading -> LoadingPosters(shelves)
            rail.items.isNotEmpty() -> BrowsePosters(rail.items, model, titleActions, menu, shelves, postersEnabled, isPrimarySection)
            else -> Column(Modifier.fillMaxWidth().padding(horizontal = shelves.gutter)) {
                WpText(rail.error ?: "No items right now.", WpType.Sub, Wp.SecondaryLabel)
                Box(
                    Modifier
                        .heightIn(min = LocalTandemLayout.current.minFocusTarget)
                        .tvFocus(shape = WpButtonShape, scale = 1.04f, focusedBackground = Wp.Raised)
                        .clip(WpButtonShape)
                        .clickableNoRipple(model::refreshHome)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    WpText("Try again", WpType.SubMedium, Wp.Accent)
                }
            }
        }
    }
}

@Composable
private fun DiscoverShelf(
    title: String,
    shelves: DiscoverShelves,
    action: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val tv = LocalTandemLayout.current.tv
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (shelves.short) 9.dp else if (tv) 6.dp else 12.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(start = shelves.gutter, end = if (tv) 48.dp else shelves.gutter),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WpText(
                title,
                if (shelves.short) WpType.Title else WpType.RailTitle,
                Wp.Label,
                Modifier.weight(1f).semantics { heading() },
            )
            action?.invoke()
        }
        content()
    }
}

@Composable
private fun BrowsePosters(
    titles: List<MediaItem>,
    model: TandemModel,
    titleActions: (MediaItem) -> List<DiscoverMenuAction>,
    menu: DiscoverPosterMenuState,
    shelves: DiscoverShelves,
    postersEnabled: Boolean,
    isPrimarySection: Boolean,
) {
    val bridge = LocalTvFocusBridge.current
    ShelfPosters(shelves) {
        itemsIndexed(titles, key = { _, item -> item.id }) { index, item ->
            val onOpen = { model.openMedia(item) }
            DiscoverPoster(
                item = item,
                enabled = postersEnabled,
                posterWidth = shelves.posterWidth,
                onOpen = onOpen,
                menu = menu,
                modifier = Modifier
                    .tvLeftToRail(enabled = index == 0)
                    .then(
                        if (isPrimarySection && index == 0 && bridge != null) {
                            Modifier.focusRequester(bridge.contentFocus)
                        } else {
                            Modifier
                        },
                    ),
            ) {
                listOf(DiscoverMenuAction("View details", WpIcons.Info, run = onOpen)) + titleActions(item)
            }
        }
    }
}

@Composable
private fun ShelfPosters(shelves: DiscoverShelves, content: LazyListScope.() -> Unit) {
    val tv = LocalTandemLayout.current.tv
    LazyRow(
        contentPadding = if (tv) {
            PaddingValues(start = shelves.gutter, end = 48.dp, top = 10.dp, bottom = 10.dp)
        } else {
            PaddingValues(horizontal = shelves.gutter)
        },
        horizontalArrangement = Arrangement.spacedBy(shelves.posterGap),
        content = content,
    )
}

@Composable
private fun LoadingRail(shelves: DiscoverShelves) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            Modifier.padding(start = shelves.gutter).size(150.dp, if (shelves.short) 22.dp else 27.dp)
                .background(Wp.Group, WpGroupShape),
        )
        LoadingPosters(shelves)
    }
}

@Composable
private fun LoadingPosters(shelves: DiscoverShelves) {
    val titleHeight = with(LocalDensity.current) { WpType.Micro.lineHeight.toDp() }
    Row(
        modifier = Modifier.fillMaxWidth().clearAndSetSemantics { }.clipToBounds()
            .wrapContentWidth(Alignment.Start, unbounded = true)
            .padding(start = shelves.gutter, bottom = 7.dp + titleHeight),
        horizontalArrangement = Arrangement.spacedBy(shelves.posterGap),
    ) {
        repeat(shelves.placeholderCount) {
            Box(Modifier.size(shelves.posterWidth, shelves.posterWidth * 1.5f).background(Wp.Group, WpPosterShape))
        }
    }
}
