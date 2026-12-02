@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.axolet.tandem.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import kotlinx.coroutines.delay
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.axolet.tandem.data.CatalogRail
import com.axolet.tandem.data.ContinueItem
import com.axolet.tandem.data.MediaItem
import com.axolet.tandem.data.progressKey

@Composable
internal fun DiscoverScreen(
    model: TandemModel,
    state: UiState,
    listState: androidx.compose.foundation.lazy.LazyListState,
    menu: DiscoverPosterMenuState,
) {
    Column(Modifier.fillMaxSize().statusBarsPadding().semantics {
        if (menu.active != null) hideFromAccessibility()
    }) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = WpMetrics.ScreenMargin, vertical = 6.dp)
                .padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WpText("Discover", WpType.LargeTitle, Wp.Label, Modifier.weight(1f))
        }

        val hasContent = state.rails.isNotEmpty() || state.continueWatching.isNotEmpty() || state.library.isNotEmpty()
        if (state.loadingHome && !hasContent) {
            HomeSkeleton()
        } else {
            UpdateFeed(model, state, listState, menu)
        }
    }
}

@Composable
private fun UpdateFeed(model: TandemModel, state: UiState, listState: androidx.compose.foundation.lazy.LazyListState, menu: DiscoverPosterMenuState) {
    val libraryIds = remember(state.library) { state.library.mapTo(HashSet()) { it.id } }
    val watchlistAction: (MediaItem) -> DiscoverMenuAction? = { item ->
        when {
            item.id in libraryIds -> DiscoverMenuAction("Remove from list", WpIcons.Trash, destructive = true) {
                model.removeFromLibrary(item)
            }
            !state.settingsLoaded || item.id in state.inProgressIds -> null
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
        val watched = key in state.watched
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
        state.rails.forEach { rail ->
            item(key = rail.key) {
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
    Column(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp)) {
        SectionTitle("Continue watching", Modifier.padding(bottom = 10.dp))
        LazyRow(
            contentPadding = PaddingValues(horizontal = WpMetrics.ScreenMargin),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(entries, key = { it.item.id }) { entry ->
                DiscoverPoster(
                    item = entry.item,
                    resume = entry,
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

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun DiscoverPoster(
    item: MediaItem,
    onOpen: () -> Unit,
    menu: DiscoverPosterMenuState,
    resume: ContinueItem? = null,
    openLabel: String = "View details",
    menuActions: () -> List<DiscoverMenuAction>,
) {
    var cardOrigin by remember { mutableStateOf(Offset.Zero) }
    var visibleBounds by remember { mutableStateOf(Rect.Zero) }
    val layer = rememberGraphicsLayer()
    DisposableEffect(layer, menu) {
        onDispose { if (menu.active?.layer === layer) menu.active = null }
    }
    val haptics = rememberHaptics()
    Column(
        Modifier
            .width(116.dp)
            .onGloballyPositioned {
                cardOrigin = it.positionInRoot()
                visibleBounds = it.boundsInRoot()
            }
            .combinedClickable(
                interactionSource = null,
                indication = null,
                role = Role.Button,
                onClickLabel = openLabel,
                onLongClickLabel = "Show actions",
                onLongClick = {
                    if (menu.active == null && !visibleBounds.isEmpty) {
                        menu.active = DiscoverPosterSelection(item.name, layer, cardOrigin, visibleBounds, menuActions())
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
                if (menu.active?.layer === layer) {
                    layer.record { this@drawWithContent.drawContent() }
                } else {
                    drawContent()
                }
            },
    ) {
        DiscoverArtwork(item.poster, resume?.fraction, contentDescription = item.name.takeIf { resume == null })
        Spacer(Modifier.height(7.dp))
        WpText(item.name, WpType.Micro, Wp.Label, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(WpPosterShape)) {
        val artworkSemantics = if (contentDescription == null) Modifier.clearAndSetSemantics { } else Modifier
        Poster(poster, Modifier.fillMaxSize().then(artworkSemantics), contentDescription = contentDescription)
        if (progress != null) {
            Box(
                Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Wp.Tertiary),
            ) {
                Box(
                    Modifier.fillMaxWidth(progress.coerceIn(0.02f, 1f)).height(3.dp).background(Wp.Accent),
                )
            }
        }
    }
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
        if (rail.items.isEmpty()) {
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

/**
 * Skeleton while the home catalog first loads. It starts static: a short wait should cost no
 * animation frames at all, and the first rails frame then lands on a still surface. Only a wait
 * that proves long earns the pulse.
 */
@Composable
private fun HomeSkeleton() {
    val pulsing by produceState(false) {
        delay(600)
        value = true
    }
    val alpha = if (pulsing) {
        val transition = rememberInfiniteTransition(label = "skeleton")
        val animated by transition.animateFloat(
            initialValue = 0.55f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
            label = "skeleton-alpha",
        )
        animated
    } else {
        0.7f
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        repeat(3) {
            Column(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp)) {
                Box(
                    Modifier
                        .padding(horizontal = WpMetrics.ScreenMargin)
                        .padding(bottom = 10.dp)
                        .width(150.dp)
                        .height(22.dp)
                        .clip(WpGroupShape)
                        .alpha(alpha)
                        .background(Wp.Group),
                )
                Row(
                    Modifier.padding(horizontal = WpMetrics.ScreenMargin),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    repeat(3) {
                        Box(
                            Modifier
                                .width(116.dp)
                                .height(174.dp)
                                .clip(WpPosterShape)
                                .alpha(alpha)
                                .background(Wp.Group),
                        )
                    }
                }
            }
        }
    }
}
