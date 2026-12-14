package com.axolet.tandem.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.axolet.tandem.data.Episode
import com.axolet.tandem.data.MediaItem
import com.axolet.tandem.data.progressKey
import com.axolet.tandem.sync.RoomPhase
import com.axolet.tandem.sync.RoomRole

@Composable
fun DetailScreen(model: TandemModel, state: UiState, detail: MediaItem?) {
    var trailerOpen by remember(detail?.id) { mutableStateOf(false) }
    // A film that takes the whole screen ends the trailer, and it must not come back afterwards.
    LaunchedEffect(state.playback.visible) {
        if (state.playback.visible) trailerOpen = false
    }
    val trailers = remember(detail?.id, detail?.trailer, detail?.alternateTrailers) {
        detail?.let { listOfNotNull(it.trailer) + it.alternateTrailers }.orEmpty()
    }
    val tv = LocalTandemLayout.current.tv
    Box(Modifier.fillMaxSize().background(Wp.Canvas)) {
        if (tv && detail != null) {
            val heroArt = detail.background ?: detail.poster
            if (!heroArt.isNullOrBlank()) {
                Poster(
                    heroArt,
                    Modifier.fillMaxSize(),
                    shape = RectangleShape,
                    fadeIn = false,
                )
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.horizontalGradient(
                            0f to Wp.Canvas.copy(alpha = 0.94f),
                            0.45f to Wp.Canvas.copy(alpha = 0.80f),
                            1f to Wp.Canvas.copy(alpha = 0.56f),
                        ),
                    ),
                )
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            0f to Wp.Canvas.copy(alpha = 0.35f),
                            0.55f to Wp.Canvas.copy(alpha = 0.65f),
                            1f to Wp.Canvas,
                        ),
                    ),
                )
            }
        }
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .safeHorizontalPadding()
                .then(if (tv) Modifier.padding(horizontal = 48.dp, vertical = 27.dp) else Modifier),
            contentAlignment = Alignment.TopCenter,
        ) {
            val contentWidth = if (tv) maxWidth else minOf(maxWidth, 1140.dp, LocalTandemLayout.current.phoneContentLimit)
            Column(Modifier.width(contentWidth).fillMaxHeight()) {
                if (detail == null && state.loadingDetail) {
                    DetailSkeleton(onBack = model::closeDetail)
                } else if (detail != null) {
                    DetailContent(
                        model = model,
                        state = state,
                        detail = detail,
                        contentWidth = contentWidth,
                        onOpenTrailer = if (trailers.isEmpty()) null else ({ trailerOpen = true }),
                    )
                }
            }
        }
        if (trailerOpen && detail != null && state.detail?.id == detail.id && trailers.isNotEmpty() && !state.playback.visible) {
            TrailerFlyout(trailers, detail.name, onDismiss = { trailerOpen = false })
        }
    }
}

@Composable
private fun DetailControls(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable () -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButtonPlain(
            icon = WpIcons.ChevronLeft,
            contentDescription = "Back",
            tint = Wp.Label,
            onClick = onBack,
            modifier = Modifier.clip(CircleShape).background(Wp.Canvas.copy(alpha = 0.75f)),
            size = WpMetrics.MinTouch,
            glyph = 18.dp,
            tooltip = "Back",
        )
        actions()
    }
}

@Composable
private fun DetailContent(
    model: TandemModel,
    state: UiState,
    detail: MediaItem,
    contentWidth: Dp,
    onOpenTrailer: (() -> Unit)?,
) {
    val isGuest = state.room.role == RoomRole.GUEST && state.room.phase == RoomPhase.LIVE
    val seasons = detail.videos.map { it.season }.distinct().sorted()
    val seasonEpisodes = detail.videos.filter { it.season == state.selectedSeason }.sortedBy { it.episode }
    val episodes = seasonEpisodes.ifEmpty { detail.videos.sortedBy { it.episode } }
    var episodeMenu by remember(detail.id) { mutableStateOf<Episode?>(null) }
    var panel by remember(detail.id) { mutableStateOf<DetailPanel?>(null) }
    val selectedEpisode = state.selectedEpisode
    val continueEntry = state.continueEntries[detail.id]
    // The bar mark is the title's own, so it means the same thing as the Discover menu's mark;
    // single episodes keep their own action in the episode menu.
    val titleWatchedKey = progressKey(detail.id, null)
    val isWatched = titleWatchedKey in state.watched
    val inLibrary = state.library.any { it.id == detail.id }

    val bannerActions: @Composable () -> Unit = {
        Row(
            Modifier.clip(CircleShape).background(Wp.Canvas.copy(alpha = 0.72f)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onOpenTrailer != null) {
                IconButtonPlain(
                    icon = WpIcons.Trailer,
                    contentDescription = "Watch trailer",
                    tint = Wp.Label,
                    onClick = onOpenTrailer,
                    size = WpMetrics.MinTouch,
                    glyph = 20.dp,
                    tooltip = "Watch trailer",
                )
            }
            DetailToggle(
                selected = isWatched,
                label = if (isWatched) "Mark as unwatched" else "Mark as watched",
                onClick = { model.toggleWatched(titleWatchedKey, detail) },
            ) {
                WatchedIcon(isWatched)
            }
            DetailToggle(
                selected = inLibrary,
                label = if (inLibrary) "Remove from library" else "Add to library",
                onClick = { model.toggleLibrary(detail) },
            ) {
                LibraryIcon(inLibrary)
            }
        }
    }
    val layout = LocalTandemLayout.current
    val tv = layout.tv
    val wide = layout.supportsTwoPanes
    val artworkWidth = when {
        tv -> (contentWidth * 0.28f).coerceIn(200.dp, 300.dp)
        wide -> (contentWidth * 0.37f).coerceIn(180.dp, 420.dp)
        else -> 0.dp
    }
    val primaryActionFocus = remember(detail.id) { FocusRequester() }
    val requestTvFocus = rememberTvFocusRequester()
    val overlayOpen = state.sourceSheet || state.roomSheet || panel != null || episodeMenu != null
    LaunchedEffect(tv, detail.id, overlayOpen, state.playback.visible) {
        if (tv && !overlayOpen && !state.playback.visible) {
            requestTvFocus(primaryActionFocus, null)
        }
    }
    // Keep the list and its item keys in place when the artwork moves out of the scroll.
    val listState = key(detail.id) { rememberLazyListState() }
    if (wide && !tv) {
        DetailControls(
            onBack = model::closeDetail,
            modifier = Modifier.statusBarsPadding(),
            actions = bannerActions,
        )
    }
    Box(Modifier.fillMaxSize().navigationBarsPadding()) {
        if (wide) {
            BoxWithConstraints(
                Modifier.width(artworkWidth).fillMaxHeight().padding(
                    start = if (tv) 0.dp else 24.dp,
                    end = if (tv) 28.dp else 24.dp,
                    top = if (tv) 4.dp else 12.dp,
                    bottom = 12.dp,
                ),
                contentAlignment = Alignment.TopCenter,
            ) {
                val posterWidth = minOf(maxWidth, maxHeight * (2f / 3f), 328.dp)
                Poster(detail.poster ?: detail.background, Modifier.width(posterWidth).aspectRatio(2f / 3f))
            }
        }
        LazyColumn(
            Modifier.padding(start = artworkWidth).widthIn(max = if (tv) 820.dp else 760.dp).fillMaxSize(),
            state = listState,
            contentPadding = if (tv) PaddingValues(bottom = 24.dp) else PaddingValues(0.dp),
        ) {
            if (!wide) {
                item(key = "banner") {
                    DetailBanner(detail, onBack = model::closeDetail, actions = bannerActions)
                }
            }
            item(key = "hero") {
                if (wide) {
                    WpText(
                        detail.name,
                        WpType.LargeTitle,
                        modifier = Modifier.padding(horizontal = WpMetrics.ScreenMargin, vertical = if (tv) 4.dp else 10.dp)
                            .semantics { heading() },
                    )
                }
                DetailFacts(detail, onImdb = { model.openImdb(detail.id) }, alignStart = wide)
                if (tv) {
                    TvDetailActionRow(
                        detail = detail,
                        isGuest = isGuest,
                        canContinue = continueEntry != null,
                        selectedEpisode = selectedEpisode,
                        inLibrary = inLibrary,
                        isWatched = isWatched,
                        primaryFocus = primaryActionFocus,
                        onPlay = {
                            when {
                                isGuest -> model.requestMovie(detail)
                                continueEntry != null -> model.resumeContinue(continueEntry)
                                else -> model.showSources()
                            }
                        },
                        onSources = if (!isGuest) model::showSources else null,
                        onToggleLibrary = { model.toggleLibrary(detail) },
                        onToggleWatched = { model.toggleWatched(titleWatchedKey, detail) },
                        onOpenTrailer = onOpenTrailer,
                    )
                } else {
                    DetailPlaybackActions(
                        detail = detail,
                        isGuest = isGuest,
                        canContinue = continueEntry != null,
                        selectedEpisode = selectedEpisode,
                    ) {
                        when {
                            isGuest -> model.requestMovie(detail)
                            continueEntry != null -> model.resumeContinue(continueEntry)
                            else -> model.showSources()
                        }
                    }
                }
            }
            if (state.detailError != null) {
                item(key = "detail-error") {
                    InsetGroup(header = "Details") {
                        GroupRow(onClick = null) {
                            Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                                WpText(state.detailError, WpType.Sub, Wp.Red)
                                WpText(
                                    "Try again",
                                    WpType.SubMedium,
                                    Wp.Accent,
                                    Modifier
                                        .padding(top = 6.dp)
                                        .heightIn(min = 28.dp)
                                        .clickableNoRipple { model.openMedia(detail) },
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                }
            }
            if (detail.description?.isNotBlank() == true) {
                item(key = "synopsis") {
                    DetailPreviewCard(
                        header = "Overview",
                        preview = detail.description,
                        action = "Read full overview",
                        maxLines = 3,
                        onOpen = { panel = DetailPanel.Overview },
                    )
                }
            }
            if (detail.cast.isNotEmpty() || detail.director.isNotEmpty()) {
                item(key = "cast") {
                    DetailPreviewCard(
                        header = "Cast & crew",
                        preview = detail.cast.ifEmpty { detail.director }.take(2).joinToString(", "),
                        action = "View cast & crew",
                        maxLines = 2,
                        onOpen = { panel = DetailPanel.Cast },
                    )
                }
            }
            if (episodes.isNotEmpty()) {
                item(key = "episodes-header") {
                    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = WpMetrics.ScreenMargin),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            WpText("Episodes", WpType.RailTitle, Wp.Label, Modifier.weight(1f))
                            WpText(
                                if (episodes.size == 1) "1 episode" else "${episodes.size} episodes",
                                WpType.Micro,
                                Wp.SecondaryLabel,
                            )
                        }
                        if (seasons.size > 1) {
                            SeasonPicker(seasons, state.selectedSeason, model::selectSeason)
                        }
                    }
                }
                itemsIndexed(episodes, key = { _, episode -> episode.id }) { index, episode ->
                    // Episode rows stay individual lazy items so a 20-episode season scrolls
                    // without measuring the whole list at once.
                    Column(
                        Modifier
                            .padding(horizontal = WpMetrics.ScreenMargin)
                            .clip(detailRowShape(index, episodes.size))
                            .background(Wp.Group),
                    ) {
                        if (index > 0) GroupDivider()
                        EpisodeCard(
                            episode = episode,
                            watched = progressKey(detail.id, episode) in state.watched,
                            selected = selectedEpisode?.id == episode.id,
                            onPlay = { model.selectEpisode(episode) },
                            onLongPress = { episodeMenu = episode },
                        )
                    }
                }
                item(key = "episodes-tail") { Spacer(Modifier.height(18.dp)) }
            }
        }
    }

    when (panel) {
        DetailPanel.Overview -> detail.description?.let { description ->
            DetailReadingSheet(title = "Overview", onDismiss = { panel = null }) {
                item {
                    TvFocusableCard {
                        InsetGroup {
                            GroupRow {
                                WpText(description, WpType.Body, modifier = Modifier.padding(vertical = 14.dp))
                            }
                        }
                    }
                }
            }
        }
        DetailPanel.Cast -> CastSheet(
            detail,
            onDismiss = { panel = null },
            onOpenCredits = { model.openImdb(detail.id, fullCredits = true) },
        )
        null -> Unit
    }

    episodeMenu?.let { episode ->
        EpisodeMenu(
            episode = episode,
            watched = progressKey(detail.id, episode) in state.watched,
            onDismiss = { episodeMenu = null },
            onToggleWatched = { model.toggleWatched(progressKey(detail.id, episode), detail) },
        )
    }
}

private enum class DetailPanel { Overview, Cast }

@Composable
private fun DetailPreviewCard(
    header: String,
    preview: String,
    action: String,
    maxLines: Int,
    onOpen: () -> Unit,
) {
    InsetGroup(header = header, modifier = Modifier.padding(bottom = 18.dp)) {
        GroupRow(onClick = onOpen, modifier = Modifier.semantics { role = Role.Button }) {
            Column(
                Modifier.weight(1f).padding(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                WpText(preview, WpType.Sub, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
                WpText(action, WpType.SubMedium, Wp.Accent)
            }
            Spacer(Modifier.width(12.dp))
            Icon(WpIcons.ChevronRight, contentDescription = null, tint = Wp.Tertiary, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun DetailReadingSheet(
    title: String,
    onDismiss: () -> Unit,
    content: LazyListScope.(SheetDismiss) -> Unit,
) {
    WpSheet(onDismiss = onDismiss) { sheet ->
        SheetTitleRow(title, onDismiss = sheet::close)
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f, fill = false),
            contentPadding = PaddingValues(top = 4.dp, bottom = 12.dp),
            content = { content(sheet) },
        )
        Spacer(Modifier.navigationBarsPadding().height(8.dp))
    }
}

@Composable
private fun CastSheet(detail: MediaItem, onDismiss: () -> Unit, onOpenCredits: () -> Unit) {
    DetailReadingSheet(title = "Cast & crew", onDismiss = onDismiss) { sheet ->
        if (detail.director.isNotEmpty()) {
            item(key = "directors") {
                InsetGroup(
                    header = if (detail.director.size == 1) "Director" else "Directors",
                    modifier = Modifier.padding(bottom = if (detail.cast.isEmpty()) 0.dp else 16.dp),
                ) {
                    detail.director.forEachIndexed { index, name ->
                        if (index > 0) GroupDivider()
                        GroupRow { WpText(name, WpType.Body, modifier = Modifier.padding(vertical = 10.dp)) }
                    }
                }
            }
        }
        if (detail.cast.isNotEmpty()) {
            item(key = "cast-header") {
                WpText(
                    "Cast",
                    WpType.Sub,
                    Wp.SecondaryLabel,
                    Modifier.padding(start = WpMetrics.GroupTextInset, bottom = 7.dp),
                )
            }
            itemsIndexed(detail.cast) { index, name ->
                Column(
                    Modifier.padding(horizontal = WpMetrics.ScreenMargin)
                        .clip(detailRowShape(index, detail.cast.size))
                        .background(Wp.Group),
                ) {
                    if (index > 0) GroupDivider()
                    GroupRow { WpText(name, WpType.Body, modifier = Modifier.padding(vertical = 10.dp)) }
                }
            }
        }
        if (detail.id.startsWith("tt")) {
            item(key = "full-credits") {
                InsetGroup(modifier = Modifier.padding(top = 12.dp)) {
                    GroupRow(
                        onClick = { sheet.closeThen(onOpenCredits) },
                        modifier = Modifier.semantics { role = Role.Button },
                    ) {
                        WpText("Full credits on IMDb", WpType.Body, Wp.Accent, Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        Icon(WpIcons.ArrowUpRight, contentDescription = null, tint = Wp.Accent, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }
    }
}

private fun detailRowShape(index: Int, count: Int): Shape = when {
    count == 1 -> WpGroupShape
    index == 0 -> RoundedCornerShape(topStart = WpMetrics.GroupCorner, topEnd = WpMetrics.GroupCorner)
    index == count - 1 -> RoundedCornerShape(bottomStart = WpMetrics.GroupCorner, bottomEnd = WpMetrics.GroupCorner)
    else -> RectangleShape
}

@Composable
private fun DetailFacts(detail: MediaItem, onImdb: () -> Unit, alignStart: Boolean) {
    val hasImdb = detail.id.startsWith("tt")
    val rating = detail.imdbRating?.takeIf { it.isNotBlank() }
    val facts = listOfNotNull(
        detail.releaseInfo?.takeIf { it.isNotBlank() },
        detail.runtime?.takeIf { it.isNotBlank() },
        rating?.takeUnless { hasImdb }?.let { "IMDb $it" },
    ).joinToString(" · ")
    val genres = detail.genres.filter { it.isNotBlank() }.distinct().joinToString(" · ")
    Column(
        Modifier.fillMaxWidth().padding(horizontal = WpMetrics.ScreenMargin),
        horizontalAlignment = if (alignStart) Alignment.Start else Alignment.CenterHorizontally,
    ) {
        if (facts.isNotEmpty() || hasImdb) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (facts.isNotEmpty()) {
                    WpText(
                        facts, WpType.Micro, Wp.SecondaryLabel,
                        modifier = Modifier.weight(1f, fill = false),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (hasImdb) ImdbLink(rating, onImdb)
            }
        }
        if (genres.isNotEmpty()) {
            WpText(
                genres, WpType.Micro, Wp.SecondaryLabel,
                textAlign = if (alignStart) TextAlign.Start else TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ImdbLink(rating: String?, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = rememberHaptics()
    val tv = LocalTandemLayout.current.tv
    Row(
        Modifier
            .heightIn(min = if (tv) 40.dp else WpMetrics.MinTouch)
            .pressScale(pressed, minScale = 0.94f)
            .tvFocus(shape = RoundedCornerShape(8.dp), scale = 1.04f, focusedBackground = Wp.Raised)
            .clip(RoundedCornerShape(8.dp))
            .clickable(interactionSource = interaction, indication = null, role = Role.Button) {
                haptics.tap()
                onClick()
            }
            .padding(horizontal = if (tv) 8.dp else 0.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WpText(listOfNotNull("IMDb", rating).joinToString(" "), WpType.Caption, Wp.Accent, maxLines = 1)
        Icon(WpIcons.ArrowUpRight, contentDescription = null, tint = Wp.Accent, modifier = Modifier.size(if (tv) 14.dp else 11.dp))
    }
}

/**
 * One episode in the visible list. A tap plays it (the source picker opens from there), a
 * long-press opens the state-aware watched menu without starting a download.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun EpisodeCard(
    episode: Episode,
    watched: Boolean,
    selected: Boolean,
    onPlay: () -> Unit,
    onLongPress: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = rememberHaptics()
    val tv = LocalTandemLayout.current.tv
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = if (tv) 76.dp else 62.dp)
            .tvFocus(shape = RoundedCornerShape(14.dp), insetRing = true, focusedBackground = Wp.Raised)
            .background(if (pressed) Wp.Pressed else Color.Transparent)
            .then(
                if (tv) {
                    Modifier.clickable(interactionSource = interaction, indication = null) { onPlay() }
                } else {
                    Modifier.combinedClickable(
                        interactionSource = interaction,
                        indication = null,
                        onClick = {
                            haptics.tap()
                            onPlay()
                        },
                        onLongClick = {
                            haptics.tap()
                            onLongPress()
                        },
                    )
                },
            )
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(106.dp)) {
            Poster(
                episode.thumbnail,
                Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                contentDescription = episode.title,
            )
            if (watched) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(16.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Wp.Accent),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        WpIcons.Check,
                        contentDescription = "Watched",
                        tint = Wp.OnAccent,
                        modifier = Modifier.size(11.dp),
                    )
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            WpText(
                "${episode.episode}. ${episode.title}",
                WpType.Body,
                if (selected) Wp.Accent else Wp.Label,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val subline = episode.overview?.takeIf { it.isNotBlank() }
                ?: when {
                    selected -> "Now selected"
                    watched -> "Watched"
                    else -> null
                }
            if (subline != null) {
                WpText(
                    subline,
                    WpType.Micro,
                    Wp.SecondaryLabel,
                    Modifier.padding(top = 2.dp),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (selected) {
            Spacer(Modifier.width(8.dp))
            Icon(WpIcons.Play, contentDescription = "Selected episode", tint = Wp.Accent, modifier = Modifier.size(16.dp))
        }
    }
}

/** Long-press menu: only the actions that make sense for this episode right now. */
@Composable
private fun EpisodeMenu(
    episode: Episode,
    watched: Boolean,
    onDismiss: () -> Unit,
    onToggleWatched: () -> Unit,
) {
    WpSheet(onDismiss = onDismiss) { sheet ->
        SheetScrollBody {
            Column(Modifier.fillMaxWidth().padding(horizontal = WpMetrics.ScreenMargin).padding(bottom = 10.dp)) {
                WpText("S${episode.season}E${episode.episode}", WpType.Micro, Wp.SecondaryLabel)
                WpText(episode.title, WpType.Title, Wp.Label, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            InsetGroup {
                GroupRow(onClick = { sheet.closeThen(onToggleWatched) }) {
                    Icon(
                        if (watched) WpIcons.Xmark else WpIcons.Check,
                        contentDescription = null,
                        tint = Wp.Accent,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(12.dp))
                    WpText(
                        if (watched) "Mark as unwatched" else "Mark as watched",
                        WpType.Body,
                        Wp.Accent,
                        Modifier.weight(1f),
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            InsetGroup {
                GroupRow(onClick = sheet::close) {
                    WpText("Cancel", WpType.Body, Wp.Label, Modifier.weight(1f), textAlign = TextAlign.Center)
                }
            }
            Spacer(Modifier.navigationBarsPadding().height(14.dp))
        }
    }
}

@Composable
private fun DetailBanner(detail: MediaItem, onBack: () -> Unit, actions: @Composable () -> Unit) {
    val layout = LocalTandemLayout.current
    val bannerSize = if (layout.short) Modifier.height(layout.height * 0.46f) else Modifier.aspectRatio(3f / 2f)
    Box(Modifier.fillMaxWidth().then(bannerSize)) {
        Poster(
            detail.background ?: detail.poster,
            Modifier.fillMaxSize(),
            shape = RectangleShape,
        )
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(
                    0f to Wp.Canvas.copy(alpha = 0.16f),
                    0.45f to Wp.Canvas.copy(alpha = 0.02f),
                    0.72f to Wp.Canvas.copy(alpha = 0.62f),
                    1f to Wp.Canvas,
                ),
            ),
        )
        BannerTitle(detail, Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp))
        DetailControls(
            onBack = onBack,
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding(),
            actions = actions,
        )
    }
}

@Composable
private fun BannerTitle(detail: MediaItem, modifier: Modifier) {
    Box(modifier.fillMaxWidth().heightIn(min = 60.dp), contentAlignment = Alignment.Center) {
        val logoUrl = detail.logo
        if (logoUrl != null) {
            val context = LocalContext.current
            val request = remember(context, logoUrl) {
                ImageRequest.Builder(context).data(logoUrl).crossfade(false).build()
            }
            val painter = rememberAsyncImagePainter(request, imageLoader = SingletonImageLoader.get(context))
            val state by painter.state.collectAsState()
            if (state is AsyncImagePainter.State.Success) {
                Image(
                    painter,
                    contentDescription = detail.name,
                    modifier = Modifier.fillMaxWidth(0.5f).height(60.dp).semantics { heading() },
                    contentScale = ContentScale.Fit,
                )
                return@Box
            }
        }
        WpText(
            detail.name,
            WpType.RailTitle.copy(shadow = Shadow(Color.Black, Offset(0f, 2f), 8f)),
            modifier = Modifier.fillMaxWidth(0.7f).semantics { heading() },
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TvDetailActionRow(
    detail: MediaItem,
    isGuest: Boolean,
    canContinue: Boolean,
    selectedEpisode: Episode?,
    inLibrary: Boolean,
    isWatched: Boolean,
    primaryFocus: FocusRequester,
    onPlay: () -> Unit,
    onSources: (() -> Unit)?,
    onToggleLibrary: () -> Unit,
    onToggleWatched: () -> Unit,
    onOpenTrailer: (() -> Unit)?,
) {
    val playLabel = when {
        isGuest -> "Ask host to play"
        canContinue -> "Continue"
        detail.videos.isEmpty() || selectedEpisode == null -> "Play"
        else -> "Play S${selectedEpisode.season}E${selectedEpisode.episode}"
    }
    FlowRow(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = WpMetrics.ScreenMargin)
            .padding(top = 14.dp, bottom = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PrimaryButton(
            text = playLabel,
            onClick = onPlay,
            modifier = Modifier
                .widthIn(min = 160.dp)
                .focusRequester(primaryFocus)
                .testTag("tv-detail-play"),
        )
        if (onSources != null) {
            QuietButton(
                text = "Sources",
                onClick = onSources,
                modifier = Modifier.testTag("tv-detail-sources"),
            )
        }
        QuietButton(
            text = if (inLibrary) "In library" else "Library",
            onClick = onToggleLibrary,
            modifier = Modifier.testTag("tv-detail-library"),
        )
        QuietButton(
            text = if (isWatched) "Watched" else "Mark watched",
            onClick = onToggleWatched,
            modifier = Modifier.testTag("tv-detail-watched"),
        )
        if (onOpenTrailer != null) {
            CircleIconButton(
                icon = WpIcons.Trailer,
                contentDescription = "Watch trailer",
                onClick = onOpenTrailer,
                size = 56.dp,
            )
        }
    }
}

@Composable
private fun DetailPlaybackActions(
    detail: MediaItem,
    isGuest: Boolean,
    canContinue: Boolean,
    selectedEpisode: Episode?,
    onPlay: () -> Unit,
) {
    val playLabel = when {
        isGuest -> "Ask host to play"
        canContinue -> "Continue"
        detail.videos.isEmpty() || selectedEpisode == null -> "Play"
        else -> "Play S${selectedEpisode.season}E${selectedEpisode.episode}"
    }
    PrimaryButton(
        playLabel,
        onClick = onPlay,
        modifier = Modifier.padding(horizontal = WpMetrics.ScreenMargin)
            .widthIn(max = if (LocalTandemLayout.current.supportsTwoPanes) 420.dp else Dp.Infinity)
            .fillMaxWidth().padding(top = 12.dp, bottom = 18.dp),
    )
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun DetailToggle(
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = rememberHaptics()
    var tipTick by remember { mutableIntStateOf(0) }
    Box(
        Modifier
            .size(WpMetrics.MinTouch)
            .pressScale(pressed, minScale = 0.9f)
            .clip(CircleShape)
            .background(if (pressed) Wp.PressedRaised else Color.Transparent)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Checkbox,
                onClick = {
                    haptics.tap()
                    onClick()
                },
                onLongClick = {
                    haptics.tap()
                    tipTick++
                },
            )
            .semantics {
                contentDescription = label
                toggleableState = ToggleableState(selected)
            },
        contentAlignment = Alignment.Center,
    ) {
        content()
        HoldTooltip(tipTick, label)
    }
}

@Composable
private fun LibraryIcon(saved: Boolean) {
    val progress by animateFloatAsState(
        targetValue = if (saved) 1f else 0f,
        animationSpec = tween(200),
        label = "Saved bookmark",
    )
    val tint = lerp(Wp.Label, Wp.Accent, progress)
    Box(Modifier.size(21.dp), contentAlignment = Alignment.Center) {
        Icon(WpIcons.Bookmark, contentDescription = null, tint = tint, modifier = Modifier.fillMaxSize())
        if (progress > 0f) {
            Icon(WpIcons.BookmarkFill, contentDescription = null, tint = tint.copy(alpha = progress), modifier = Modifier.fillMaxSize())
            Icon(
                WpIcons.Check,
                contentDescription = null,
                tint = Wp.OnAccent.copy(alpha = progress),
                modifier = Modifier.size(9.dp),
            )
        }
    }
}

@Composable
private fun WatchedIcon(watched: Boolean) {
    val progress by animateFloatAsState(
        targetValue = if (watched) 1f else 0f,
        animationSpec = tween(200),
        label = "Watched mark",
    )
    Box(Modifier.size(21.dp), contentAlignment = Alignment.Center) {
        // A bare check while unmarked, an accent badge with a Night check once marked.
        Box(Modifier.size(20.dp).clip(CircleShape).background(Wp.Accent.copy(alpha = progress)))
        Icon(
            WpIcons.Check,
            contentDescription = null,
            tint = lerp(Wp.Label, Wp.OnAccent, progress),
            modifier = Modifier.size(14.dp),
        )
    }
}

@Composable
private fun SeasonPicker(seasons: List<Int>, selected: Int, onSelect: (Int) -> Unit) {
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = seasons.indexOf(selected).coerceAtLeast(0))
    val haptics = rememberHaptics()
    val tv = LocalTandemLayout.current.tv
    LazyRow(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        state = listState,
        contentPadding = PaddingValues(horizontal = WpMetrics.ScreenMargin, vertical = if (tv) 6.dp else 0.dp),
        horizontalArrangement = Arrangement.spacedBy(if (tv) 12.dp else 8.dp),
    ) {
        items(seasons, key = { it }) { season ->
            val isSelected = season == selected
            val shape = RoundedCornerShape(if (tv) 11.dp else 9.dp)
            val interaction = remember { MutableInteractionSource() }
            val pressed by interaction.collectIsPressedAsState()
            Box(
                Modifier
                    .heightIn(min = if (tv) 50.dp else WpMetrics.MinTouch)
                    .pressScale(pressed, minScale = 0.94f)
                    .tvFocus(shape = shape, scale = 1.05f, focusedBackground = Wp.Raised)
                    .selectable(
                        selected = isSelected,
                        interactionSource = interaction,
                        indication = null,
                        role = Role.Tab,
                        onClick = {
                            haptics.tap()
                            onSelect(season)
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                WpText(
                    if (season == 0) "Specials" else "Season $season",
                    WpType.Caption,
                    if (isSelected) Wp.Label else Wp.SecondaryLabel,
                    Modifier
                        .clip(shape)
                        .background(if (isSelected) Wp.Raised else Wp.Group)
                        .then(if (isSelected) Modifier.border(1.dp, Wp.Accent, shape) else Modifier)
                        .padding(horizontal = if (tv) 16.dp else 13.dp, vertical = if (tv) 10.dp else 8.dp),
                )
            }
        }
    }
}

/** Static graphite placeholders while metadata loads. */
@Composable
private fun DetailSkeleton(onBack: () -> Unit) {
    val wide = LocalTandemLayout.current.supportsTwoPanes
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Box(
                Modifier
                    .fillMaxWidth()
                    .then(if (wide) Modifier.heightIn(min = 60.dp) else Modifier.aspectRatio(3f / 2f))
                    .background(if (wide) Wp.Canvas else Wp.Group),
            ) {
                DetailControls(onBack = onBack, modifier = Modifier.statusBarsPadding())
            }
        }
        item {
            Column(Modifier.padding(WpMetrics.ScreenMargin)) {
                Box(Modifier.fillMaxWidth(0.7f).height(28.dp).clip(WpGroupShape).background(Wp.Group))
                Spacer(Modifier.height(10.dp))
                Box(Modifier.width(180.dp).height(15.dp).clip(WpGroupShape).background(Wp.Group))
            }
        }
    }
}
