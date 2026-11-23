package com.imluckii.cinepair.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.imluckii.cinepair.data.Episode
import com.imluckii.cinepair.data.MediaItem
import com.imluckii.cinepair.sync.RoomPhase
import com.imluckii.cinepair.sync.RoomRole

@Composable
fun DetailScreen(model: CinepairModel, state: UiState, detail: MediaItem?) {
    Box(Modifier.fillMaxSize().background(Wp.Canvas)) {
        if (detail == null && state.loadingDetail) {
            DetailSkeleton()
        } else if (detail != null) {
            DetailContent(model, state, detail)
        }
        CircleIconButton(
            icon = WpIcons.ChevronLeft,
            contentDescription = "Back",
            onClick = model::closeDetail,
            modifier = Modifier
                .statusBarsPadding()
                .padding(start = 14.dp, top = 10.dp),
        )
    }
}

@Composable
private fun DetailContent(model: CinepairModel, state: UiState, detail: MediaItem) {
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

    LazyColumn(Modifier.fillMaxSize(), contentPadding = rememberTabBarPadding()) {
        item(key = "art") {
            Poster(
                detail.background ?: detail.poster,
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f),
                shape = androidx.compose.ui.graphics.RectangleShape,
                contentDescription = detail.name,
            )
        }
        item(key = "head") { TitleBlock(detail, seasons, state, model, isGuest) }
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
            item(key = "episodes") {
                InsetGroup(header = episodesHeader) {
                    episodes.forEachIndexed { position, episode ->
                        if (position > 0) GroupDivider()
                        EpisodeRow(
                            episode = episode,
                            index = episode.episode,
                            selected = state.selectedEpisode?.id == episode.id,
                            onClick = { model.selectEpisode(episode) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TitleBlock(
    detail: MediaItem,
    seasons: List<Int>,
    state: UiState,
    model: CinepairModel,
    isGuest: Boolean,
) {
    Column(Modifier.padding(horizontal = WpMetrics.ScreenMargin)) {
        Spacer(Modifier.height(14.dp))
        Row {
            Poster(
                detail.poster,
                Modifier.width(96.dp).aspectRatio(2f / 3f),
                contentDescription = detail.name,
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                WpText(detail.name, WpType.RailTitle, Wp.Label)
                val meta = buildList {
                    detail.releaseInfo?.let { add(it) }
                    detail.runtime?.let { add(it) }
                    detail.imdbRating?.let { add("IMDb $it") }
                }
                if (meta.isNotEmpty()) {
                    WpText(meta.joinToString(" · "), WpType.Sub, Wp.SecondaryLabel, Modifier.padding(top = 4.dp))
                }
                if (detail.genres.isNotEmpty()) {
                    WpText(
                        detail.genres.take(4).joinToString(", "),
                        WpType.Sub,
                        Wp.SecondaryLabel,
                        Modifier.padding(top = 2.dp),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        if (isGuest) {
            PrimaryButton(
                text = "Ask host to play",
                onClick = { model.requestMovie(detail) },
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            val selected = state.selectedEpisode
            val label = if (detail.videos.isEmpty() || selected == null) {
                "Play"
            } else {
                "Play S${selected.season}E${selected.episode}"
            }
            PrimaryButton(
                text = label,
                onClick = model::showSources,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (seasons.size > 1) {
            Spacer(Modifier.height(12.dp))
            SeasonPicker(seasons, state.selectedSeason, model::selectSeason)
        }
        Spacer(Modifier.height(14.dp))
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

@Composable
private fun EpisodeRow(episode: Episode, index: Int, selected: Boolean, onClick: () -> Unit) {
    GroupRow(onClick = onClick) {
        Poster(episode.thumbnail, Modifier.size(width = 92.dp, height = 52.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            WpText(
                "$index. ${episode.title}",
                WpType.Body,
                Wp.Label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (episode.overview?.isNotBlank() == true) {
                WpText(
                    episode.overview,
                    WpType.Sub,
                    Wp.SecondaryLabel,
                    Modifier.padding(top = 2.dp),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (selected) {
            Spacer(Modifier.width(8.dp))
            Icon(WpIcons.Check, contentDescription = "Selected", tint = Wp.Accent, modifier = Modifier.size(20.dp))
        }
    }
}

/** Static graphite placeholders while metadata loads. */
@Composable
private fun DetailSkeleton() {
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .background(Wp.Group),
            )
        }
        item {
            Row(Modifier.padding(WpMetrics.ScreenMargin)) {
                Box(Modifier.width(96.dp).aspectRatio(2f / 3f).clip(WpPosterShape).background(Wp.Group))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Box(Modifier.fillMaxWidth(0.7f).height(22.dp).clip(WpGroupShape).background(Wp.Group))
                    Spacer(Modifier.height(10.dp))
                    Box(Modifier.width(120.dp).height(15.dp).clip(WpGroupShape).background(Wp.Group))
                }
            }
        }
    }
}
