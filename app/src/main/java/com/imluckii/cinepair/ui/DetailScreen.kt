package com.imluckii.cinepair.ui

import android.annotation.SuppressLint
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
    var trailerOpen by remember(detail.id) { mutableStateOf(false) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = rememberTabBarPadding()) {
        item(key = "hero") { Hero(detail, seasons, isGuest, state, model) }
        item(key = "actions") {
            ActionGroup(detail, onTrailer = { trailerOpen = true }, onImdb = { model.openImdb(detail.id) })
            Spacer(Modifier.height(18.dp))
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

    if (trailerOpen && detail.trailer != null) {
        TrailerDialog(videoId = detail.trailer, onDismiss = { trailerOpen = false })
    }
}

/**
 * Full-bleed backdrop with the title sitting on a scrim: the artwork is the page, not a
 * thumbnail next to a wall of text.
 */
@Composable
private fun Hero(detail: MediaItem, seasons: List<Int>, isGuest: Boolean, state: UiState, model: CinepairModel) {
    val selected = state.selectedEpisode
    val playLabel = if (detail.videos.isEmpty() || selected == null) {
        "Play"
    } else {
        "Play S${selected.season}E${selected.episode}"
    }
    Box(Modifier.fillMaxWidth().aspectRatio(0.86f)) {
        Poster(
            detail.background ?: detail.poster,
            Modifier.fillMaxSize(),
            shape = RectangleShape,
            contentDescription = detail.name,
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color(0x66000000),
                        0.42f to Color(0x22000000),
                        0.66f to Color(0xCC000000),
                        1f to Wp.Canvas,
                    ),
                ),
        )
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(horizontal = WpMetrics.ScreenMargin)
                .padding(bottom = 16.dp),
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
            if (isGuest) {
                PrimaryButton(
                    text = "Ask host to play",
                    onClick = { model.requestMovie(detail) },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                PrimaryButton(
                    text = playLabel,
                    onClick = model::showSources,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (seasons.size > 1) {
                Spacer(Modifier.height(10.dp))
                SeasonPicker(seasons, state.selectedSeason, model::selectSeason)
            }
        }
    }
}

/** Trailer and IMDb, both one tap from the page. */
@Composable
private fun ActionGroup(detail: MediaItem, onTrailer: () -> Unit, onImdb: () -> Unit) {
    val hasTrailer = detail.trailer != null
    val hasImdb = detail.id.startsWith("tt")
    if (!hasTrailer && !hasImdb) return
    InsetGroup(header = "More") {
        if (hasTrailer) {
            GroupRow(onClick = onTrailer) {
                Icon(WpIcons.Play, contentDescription = null, tint = Wp.Accent, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                WpText("Watch trailer", WpType.Body, Wp.Accent, Modifier.weight(1f))
            }
        }
        if (hasTrailer && hasImdb) GroupDivider()
        if (hasImdb) {
            GroupRow(onClick = onImdb) {
                Icon(WpIcons.ArrowUpRight, contentDescription = null, tint = Wp.Accent, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                WpText("Open IMDb", WpType.Body, Wp.Accent, Modifier.weight(1f))
            }
        }
    }
}

/** Cinemeta's YouTube id, played inside the app instead of handing the user to YouTube. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun TrailerDialog(videoId: String, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0xF2000000))
                .clickableNoRipple(onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .clip(WpGroupShape)
                    .background(Color.Black)
                    .clickableNoRipple {}
                    .padding(bottom = 10.dp),
            ) {
                AndroidView(
                    factory = { context ->
                        WebView(context).apply {
                            setBackgroundColor(android.graphics.Color.BLACK)
                            settings.javaScriptEnabled = true
                            settings.mediaPlaybackRequiresUserGesture = false
                            settings.domStorageEnabled = true
                            settings.userAgentString = WEB_VIEW_USER_AGENT
                            webViewClient = WebViewClient()
                            loadTrailer(videoId)
                        }
                    },
                    onRelease = { view -> runCatching { view.destroy() } },
                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                )
                Row(
                    Modifier.fillMaxWidth().padding(top = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val context = LocalContext.current
                    Box(
                        Modifier
                            .heightIn(min = WpMetrics.MinTouch)
                            .padding(start = 14.dp)
                            .clickableNoRipple {
                                // If the embed is blocked on this device, the trailer is one tap away.
                                runCatching {
                                    context.startActivity(
                                        android.content.Intent(
                                            android.content.Intent.ACTION_VIEW,
                                            android.net.Uri.parse("https://youtu.be/$videoId"),
                                        ),
                                    )
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        WpText("Open in YouTube", WpType.Body, Wp.Accent)
                    }
                    Box(
                        Modifier
                            .heightIn(min = WpMetrics.MinTouch)
                            .padding(end = 14.dp)
                            .clickableNoRipple(onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        WpText("Done", WpType.Title, Wp.Accent)
                    }
                }
            }
        }
    }
}

/**
 * Handing the id straight to loadUrl() gives YouTube no Referer, which it rejects with
 * "Video player configuration error 153". A framed page with a YouTube base URL sends one.
 */
private fun WebView.loadTrailer(videoId: String) {
    val html = """
        <html>
          <head>
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <style>html,body{margin:0;background:#000;height:100%;overflow:hidden}
              iframe{position:absolute;inset:0;width:100%;height:100%;border:0}</style>
          </head>
          <body>
            <iframe
              src="https://www.youtube.com/embed/$videoId?autoplay=1&playsinline=1&rel=0&modestbranding=1"
              referrerpolicy="origin"
              allow="autoplay; encrypted-media; picture-in-picture"
              allowfullscreen></iframe>
          </body>
        </html>
    """.trimIndent()
    loadDataWithBaseURL("https://www.youtube.com", html, "text/html", "utf-8", null)
}

/** Chrome on Android; the default "wv" WebView token makes YouTube refuse the embed. */
private const val WEB_VIEW_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) " +
        "Chrome/126.0.0.0 Mobile Safari/537.36"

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
                    .aspectRatio(0.86f)
                    .background(Wp.Group),
            )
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
