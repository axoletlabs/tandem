@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.imluckii.watchparty.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.imluckii.watchparty.data.CatalogRail
import com.imluckii.watchparty.data.MediaItem
import com.imluckii.watchparty.update.UpdatePhase
import com.imluckii.watchparty.update.UpdateState

private val FilterLabels = listOf("All", "Movies", "Series")

@Composable
fun DiscoverScreen(model: WatchPartyModel, state: UiState) {
    var filter by rememberSaveable { mutableIntStateOf(0) }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = WpMetrics.ScreenMargin, vertical = 6.dp)
                .padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WpText("Discover", WpType.LargeTitle, Wp.Label, Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            Segmented(FilterLabels, filter, onSelect = { filter = it }, modifier = Modifier.width(156.dp))
        }

        when {
            state.loadingHome && state.rails.isEmpty() -> HomeSkeleton()
            state.homeError != null && state.rails.isEmpty() -> StateMessage(
                message = state.homeError ?: "Couldn't load the catalog.",
                actionLabel = "Try again",
                onAction = model::refreshHome,
            )
            else -> UpdateFeed(model, state, filter)
        }
    }
}

@Composable
private fun UpdateFeed(model: WatchPartyModel, state: UiState, filter: Int) {
    val pullState = rememberPullToRefreshState()
    val refreshing = state.loadingHome && state.rails.isNotEmpty()

    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = model::refreshHome,
        state = pullState,
        indicator = { PullIndicator(pullState, refreshing) },
    ) {
        LazyColumn(modifier = Modifier.fillMaxSize().testTag("discover-feed"), contentPadding = rememberTabBarPadding()) {
            val update = state.update
            if (update.available != null && !update.dismissed) {
                item(key = "update-card") {
                    UpdateCard(model, update)
                    Spacer(Modifier.height(14.dp))
                }
            }
            val rails = state.rails.filter { rail ->
                when (filter) {
                    1 -> rail.type.contains("movie", ignoreCase = true)
                    2 -> rail.type.contains("series", ignoreCase = true)
                    else -> true
                }
            }
            rails.forEach { rail ->
                item(key = rail.key) {
                    RailSection(rail, onOpen = model::openMedia, onRetry = model::refreshHome)
                }
            }
            if (rails.isEmpty()) {
                item {
                    StateMessage(message = "Nothing in this category yet. Pull to refresh or try another filter.")
                }
            }
        }
    }
}

/** Custom pull indicator: one quiet accent spinner, no Material ring. */
@Composable
private fun PullIndicator(state: PullToRefreshState, refreshing: Boolean) {
    val fraction = if (refreshing) 1f else state.distanceFraction
    if (fraction <= 0.02f) return
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Spinner(
            size = 22.dp,
            color = Wp.Accent,
            modifier = Modifier
                .graphicsLayer { alpha = (fraction * 2).coerceIn(0f, 1f) }
                .offset(y = 12.dp + 26.dp * fraction.coerceAtMost(1.2f)),
        )
    }
}

/** One unboxed catalog rail: heading, horizontal posters, quiet failure text. */
@Composable
private fun RailSection(rail: CatalogRail, onOpen: (MediaItem) -> Unit, onRetry: () -> Unit) {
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
                        onClick = onRetry,
                    ),
            ) {
                WpText("Try again", WpType.SubMedium, Wp.Accent)
            }
        } else {
            LazyRow(
                contentPadding = PaddingValues(horizontal = WpMetrics.ScreenMargin),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(rail.items, key = { it.id }) { item ->
                    PosterCell(item, onClick = { onOpen(item) }, modifier = Modifier.width(116.dp))
                }
            }
        }
    }
}

/** Static skeleton while the home catalog first loads. */
@Composable
private fun HomeSkeleton() {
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
                                .background(Wp.Group),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Update notice, shown only when a build is actually available and hasn't been dismissed.
 * While downloading it shows progress; when ready it offers the install.
 */
@Composable
private fun UpdateCard(model: WatchPartyModel, update: UpdateState) {
    val manifest = update.available ?: return
    Column(
        Modifier
            .padding(horizontal = WpMetrics.ScreenMargin)
            .clip(WpGroupShape)
            .background(Wp.Group)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                WpText("WatchParty ${manifest.versionName}", WpType.SubMedium, Wp.Label)
            }
            if (update.phase != UpdatePhase.DOWNLOADING) {
                Icon(
                    WpIcons.Xmark,
                    contentDescription = "Dismiss update notice",
                    tint = Wp.SecondaryLabel,
                    modifier = Modifier
                        .size(WpMetrics.MinTouch)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = model::dismissUpdate,
                        )
                        .padding(6.dp),
                )
            }
        }
        if (manifest.changelog.isNotBlank()) {
            var expanded by remember { mutableStateOf(false) }
            WpText(
                manifest.changelog.trim(),
                WpType.Sub,
                Wp.SecondaryLabel,
                Modifier
                    .padding(top = 6.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { expanded = !expanded },
                maxLines = if (expanded) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!expanded) {
                WpText(
                    "More",
                    WpType.Micro,
                    Wp.Accent,
                    Modifier.padding(top = 2.dp),
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        when (update.phase) {
            UpdatePhase.DOWNLOADING -> {
                UpdateProgressBar(update.progress)
                WpText(
                    "Downloading ${"%.0f".format(update.progress * 100)}%",
                    WpType.Micro,
                    Wp.SecondaryLabel,
                    Modifier.padding(top = 6.dp),
                )
            }
            UpdatePhase.READY -> PrimaryButton(
                text = "Install update",
                onClick = model::installUpdate,
                modifier = Modifier.fillMaxWidth(),
            )
            UpdatePhase.AVAILABLE -> PrimaryButton(
                text = "Download update",
                onClick = model::downloadUpdate,
                modifier = Modifier.fillMaxWidth(),
            )
            else -> Unit
        }
    }
}

/** Thin accent bar for download progress. */
@Composable
private fun UpdateProgressBar(progress: Float) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(3.dp)
            .clip(WpGroupShape)
            .background(Wp.Tertiary),
    ) {
        Box(
            Modifier
                .fillMaxWidth(progress.coerceIn(0.02f, 1f))
                .height(3.dp)
                .clip(WpGroupShape)
                .background(Wp.Accent),
        )
    }
}
