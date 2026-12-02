package com.axolet.tandem.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.axolet.tandem.data.Episode
import com.axolet.tandem.data.MediaItem
import com.axolet.tandem.data.progressKey
import com.axolet.tandem.sync.RoomPhase
import com.axolet.tandem.sync.RoomRole

@Composable
fun DetailScreen(model: TandemModel, state: UiState, detail: MediaItem?) {
    Column(Modifier.fillMaxSize().background(Wp.Canvas)) {
        if (detail == null && state.loadingDetail) {
            DetailSkeleton(onBack = model::closeDetail)
        } else if (detail != null) {
            DetailContent(model, state, detail)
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
        )
        actions()
    }
}

@Composable
private fun DetailContent(model: TandemModel, state: UiState, detail: MediaItem) {
    val isGuest = state.room.role == RoomRole.GUEST && state.room.phase == RoomPhase.LIVE
    val seasons = detail.videos.map { it.season }.distinct().sorted()
    val seasonEpisodes = detail.videos.filter { it.season == state.selectedSeason }.sortedBy { it.episode }
    val episodes = seasonEpisodes.ifEmpty { detail.videos.sortedBy { it.episode } }
    val episodesHeader = if (seasonEpisodes.isEmpty()) {
        "Episodes"
    } else if (state.selectedSeason == 0) {
        "Specials"
    } else {
        "Season ${state.selectedSeason}"
    }
    var trailerOpen by remember(detail.id) { mutableStateOf(false) }
    var episodeMenu by remember(detail.id) { mutableStateOf<Episode?>(null) }
    val selectedEpisode = state.selectedEpisode
    val watchedKey = progressKey(detail.id, selectedEpisode.takeIf { detail.type == "series" })
    val isWatched = watchedKey in state.watched
    val inLibrary = state.library.any { it.id == detail.id }
    val trailers = remember(detail.trailer, detail.alternateTrailers) {
        listOfNotNull(detail.trailer) + detail.alternateTrailers
    }
    val showTrailer = trailerOpen && state.detail?.id == detail.id && !state.playback.visible && trailers.isNotEmpty()

    val actions: @Composable () -> Unit = {
        Row(
            Modifier.clip(CircleShape).background(Wp.Canvas.copy(alpha = 0.75f)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showTrailer) {
                IconButtonPlain(
                    WpIcons.Xmark,
                    "Close trailer",
                    Wp.Label,
                    { trailerOpen = false },
                    size = WpMetrics.MinTouch,
                    glyph = 18.dp,
                )
            }
            DetailToggle(
                selected = inLibrary,
                icon = if (inLibrary) WpIcons.Bookmark else WpIcons.Plus,
                label = if (inLibrary) "Remove from library" else "Add to library",
                onClick = { model.toggleLibrary(detail) },
            )
            DetailToggle(
                selected = isWatched,
                icon = WpIcons.Check,
                label = if (isWatched) "Mark as unwatched" else "Mark as watched",
                onClick = { model.toggleWatched(watchedKey, detail) },
            )
            if (detail.id.startsWith("tt")) ImdbButton { model.openImdb(detail.id) }
        }
    }
    if (showTrailer) {
        // Keep the WebView outside the lazy list's clipped, scrolling layer.
        BoxWithConstraints(Modifier.fillMaxWidth().statusBarsPadding()) {
            TrailerPlayer(
                videoIds = trailers,
                title = detail.name,
                modifier = Modifier.fillMaxWidth().height(minOf(maxWidth * 9f / 16f, maxHeight * 0.7f)),
            )
        }
        DetailControls(onBack = model::closeDetail, actions = actions)
    }
    val listState = key(detail.id, showTrailer) { rememberLazyListState() }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().navigationBarsPadding(), state = listState) {
            if (!showTrailer) {
                item(key = "banner") {
                    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
                        Poster(
                            detail.background ?: detail.poster,
                            Modifier.fillMaxSize(),
                            shape = RectangleShape,
                            contentDescription = detail.name,
                        )
                        if (trailers.isNotEmpty()) {
                            TrailerButton(
                                onClick = { trailerOpen = true },
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }
                    }
                }
            }
            item(key = "hero") {
                DetailTitle(detail, seasons, isGuest, state.selectedEpisode, state.selectedSeason, model::selectSeason) {
                    trailerOpen = false
                    if (isGuest) model.requestMovie(detail) else model.showSources()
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
                    InsetGroup(header = "Overview") {
                        GroupRow {
                            WpText(
                                detail.description,
                                WpType.Sub,
                                Wp.Label,
                                Modifier.padding(vertical = 10.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                }
            }
            if (detail.cast.isNotEmpty() || detail.director.isNotEmpty()) {
                item(key = "cast") {
                    InsetGroup(header = "Cast & crew") {
                        if (detail.director.isNotEmpty()) {
                            GroupRow {
                                WpText("Director", WpType.Body, Wp.Label, Modifier.weight(1f))
                                WpText(
                                    detail.director.joinToString(", "),
                                    WpType.Body,
                                    Wp.SecondaryLabel,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        detail.cast.take(12).forEach { person ->
                            GroupDivider()
                            GroupRow { WpText(person, WpType.Body, Wp.Label) }
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                }
            }
            if (episodes.isNotEmpty()) {
                item(key = "episodes-header") {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = WpMetrics.ScreenMargin).padding(top = 2.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        WpText(episodesHeader, WpType.RailTitle, Wp.Label, Modifier.weight(1f))
                        WpText("${episodes.size} episodes", WpType.Micro, Wp.SecondaryLabel)
                    }
                }
                itemsIndexed(episodes, key = { _, episode -> episode.id }) { index, episode ->
                    // Episode rows stay individual lazy items so a 20-episode season scrolls
                    // without measuring the whole list at once.
                    val shape = when {
                        episodes.size == 1 -> WpGroupShape
                        index == 0 -> RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
                        index == episodes.lastIndex -> RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp)
                        else -> RectangleShape
                    }
                    Column(
                        Modifier
                            .padding(horizontal = WpMetrics.ScreenMargin)
                            .clip(shape)
                            .background(Wp.Group),
                    ) {
                        if (index > 0) GroupDivider()
                        EpisodeCard(
                            episode = episode,
                            watched = progressKey(detail.id, episode) in state.watched,
                            selected = selectedEpisode?.id == episode.id,
                            onPlay = {
                                trailerOpen = false
                                model.selectEpisode(episode)
                            },
                            onLongPress = { episodeMenu = episode },
                        )
                    }
                }
                item(key = "episodes-tail") { Spacer(Modifier.height(18.dp)) }
            }
        }
        if (!showTrailer) {
            DetailControls(
                onBack = model::closeDetail,
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding(),
                actions = actions,
            )
        }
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
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 62.dp)
            .background(if (pressed) Wp.Pressed else Color.Transparent)
            .combinedClickable(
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
                        tint = Wp.Canvas,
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

@Composable
private fun DetailTitle(
    detail: MediaItem,
    seasons: List<Int>,
    isGuest: Boolean,
    selectedEpisode: Episode?,
    selectedSeason: Int,
    onSelectSeason: (Int) -> Unit,
    onPlay: () -> Unit,
) {
    val playLabel = when {
        isGuest -> "Ask host to play"
        detail.videos.isEmpty() || selectedEpisode == null -> "Play"
        else -> "Play S${selectedEpisode.season}E${selectedEpisode.episode}"
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = WpMetrics.ScreenMargin, vertical = 16.dp),
    ) {
        WpText(detail.name, WpType.LargeTitle, Wp.Label, maxLines = 3, overflow = TextOverflow.Ellipsis)
        val meta = buildList {
            detail.imdbRating?.let { add("IMDb $it") }
            detail.releaseInfo?.let { add(it) }
            detail.runtime?.let { add(it) }
        }
        if (meta.isNotEmpty()) {
            WpText(meta.joinToString("  ·  "), WpType.Sub, Wp.Label, Modifier.padding(top = 6.dp))
        }
        if (detail.genres.isNotEmpty()) {
            WpText(
                detail.genres.take(4).joinToString(" · "),
                WpType.Sub,
                Wp.SecondaryLabel,
                Modifier.padding(top = 2.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(14.dp))
        PrimaryButton(playLabel, onClick = onPlay, modifier = Modifier.fillMaxWidth())
        if (seasons.size > 1) {
            Spacer(Modifier.height(10.dp))
            SeasonPicker(seasons, selectedSeason, onSelectSeason)
        }
    }
}

@Composable
private fun DetailToggle(selected: Boolean, icon: ImageVector, label: String, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = rememberHaptics()
    Box(
        Modifier
            .size(WpMetrics.MinTouch)
            .background(if (pressed) Wp.PressedRaised else Color.Transparent)
            .toggleable(
                value = selected,
                interactionSource = interaction,
                indication = null,
                role = Role.Checkbox,
                onValueChange = {
                    haptics.tap()
                    onClick()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = if (selected) Wp.Accent else Wp.Label, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun ImdbButton(onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = rememberHaptics()
    Row(
        Modifier
            .heightIn(min = WpMetrics.MinTouch)
            .background(if (pressed) Wp.PressedRaised else Color.Transparent)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClickLabel = "Open IMDb",
            ) {
                haptics.tap()
                onClick()
            }
            .padding(start = 8.dp, end = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        WpText("IMDb", WpType.Caption)
        Icon(WpIcons.ArrowUpRight, contentDescription = null, tint = Wp.Label, modifier = Modifier.size(11.dp))
    }
}

@Composable
private fun TrailerButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptics = rememberHaptics()
    Row(
        modifier
            .pressScale(pressed)
            .heightIn(min = WpMetrics.MinTouch)
            .clip(CircleShape)
            .background(if (pressed) Wp.PressedRaised else Wp.Chrome)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button) {
                haptics.tap()
                onClick()
            }
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(WpIcons.Play, contentDescription = null, tint = Wp.Label, modifier = Modifier.size(15.dp))
        WpText("Watch trailer", WpType.SubMedium)
    }
}

@Composable
private fun SeasonPicker(seasons: List<Int>, selected: Int, onSelect: (Int) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        items(seasons, key = { it }) { season ->
            val isSelected = season == selected
            Box(
                Modifier
                    .heightIn(min = WpMetrics.MinTouch)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onSelect(season) },
                contentAlignment = Alignment.Center,
            ) {
                WpText(
                    if (season == 0) "Specials" else "Season $season",
                    if (isSelected) WpType.SubMedium else WpType.Sub,
                    if (isSelected) Wp.Label else Wp.SecondaryLabel,
                )
            }
        }
    }
}

/** Static graphite placeholders while metadata loads. */
@Composable
private fun DetailSkeleton(onBack: () -> Unit) {
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(Wp.Group),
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
