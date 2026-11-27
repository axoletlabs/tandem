@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.axolet.tandem.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.delay
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.axolet.tandem.data.CatalogRail
import com.axolet.tandem.data.ContinueItem
import com.axolet.tandem.data.MediaItem
import com.axolet.tandem.update.UpdatePhase
import com.axolet.tandem.update.UpdateState

@Composable
fun DiscoverScreen(
    model: TandemModel,
    state: UiState,
    listState: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
) {
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = WpMetrics.ScreenMargin, vertical = 6.dp)
                .padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            WpText("Discover", WpType.LargeTitle, Wp.Label, Modifier.weight(1f))
        }

        when {
            state.loadingHome && state.rails.isEmpty() -> HomeSkeleton()
            state.homeError != null && state.rails.isEmpty() -> StateMessage(
                message = state.homeError ?: "Couldn't load the catalog.",
                actionLabel = "Try again",
                onAction = model::refreshHome,
            )
            else -> UpdateFeed(model, state, listState)
        }
    }
}

@Composable
private fun UpdateFeed(model: TandemModel, state: UiState, listState: androidx.compose.foundation.lazy.LazyListState) {
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize().testTag("discover-feed"), contentPadding = rememberTabBarPadding()) {
        val update = state.update
        if (update.available != null && !update.dismissed) {
            item(key = "update-card") {
                UpdateCard(model, update)
                Spacer(Modifier.height(14.dp))
            }
        }
        if (state.continueWatching.isNotEmpty()) {
            item(key = "continue-watching") {
                ContinueRail(state.continueWatching, onOpen = model::openContinue)
            }
        }
        if (state.library.isNotEmpty()) {
            item(key = "library") {
                LibraryRail(state.library, onOpen = model::openMedia, onSeeAll = model::openLibrary)
            }
        }
        state.rails.forEach { rail ->
            item(key = rail.key) {
                RailSection(rail, onOpen = model::openMedia, onRetry = model::refreshHome)
            }
        }
        if (state.rails.isEmpty()) {
            item {
                StateMessage(message = "Nothing in this category yet. Pull the catalog again in a moment.")
            }
        }
    }
}

/** Resume rail: the film still has a position, and the bar shows how far it got. */
@Composable
private fun ContinueRail(entries: List<ContinueItem>, onOpen: (ContinueItem) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp)) {
        SectionTitle("Continue watching", Modifier.padding(bottom = 10.dp))
        LazyRow(
            contentPadding = PaddingValues(horizontal = WpMetrics.ScreenMargin),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(entries, key = { it.key }) { entry ->
                Column(
                    Modifier
                        .width(116.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { onOpen(entry) },
                ) {
                    Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f)) {
                        Poster(entry.item.poster, Modifier.fillMaxSize(), contentDescription = entry.item.name)
                        Box(
                            Modifier
                                .align(Alignment.BottomStart)
                                .fillMaxWidth()
                                .height(3.dp)
                                .background(Wp.Tertiary),
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth(entry.fraction.coerceIn(0.02f, 1f))
                                    .height(3.dp)
                                    .background(Wp.Accent),
                            )
                        }
                    }
                    Spacer(Modifier.height(7.dp))
                    WpText(entry.item.name, WpType.Micro, Wp.Label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    entry.episode?.let { episode ->
                        WpText(
                            "S${episode.season} E${episode.episode}",
                            WpType.Micro,
                            Wp.SecondaryLabel,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/** Titles the owner saved on this phone; the rail previews them and "See all" opens the shelf. */
@Composable
private fun LibraryRail(items: List<MediaItem>, onOpen: (MediaItem) -> Unit, onSeeAll: () -> Unit) {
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
                        onSeeAll()
                    }
                    .padding(start = 12.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                WpText("See all", WpType.SubMedium, Wp.Accent)
            }
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = WpMetrics.ScreenMargin),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(items, key = { it.id }) { item ->
                PosterCell(item, onClick = { onOpen(item) }, modifier = Modifier.width(116.dp))
            }
        }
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

/**
 * Update notice, shown only when a build is actually available and hasn't been dismissed.
 * Failures stay on the card with their reason and a retry, so the flow never dead-ends.
 */
@Composable
private fun UpdateCard(model: TandemModel, update: UpdateState) {
    val manifest = update.available ?: return
    val notes = updateNotes(manifest.versionName, manifest.changelog)
    Column(
        Modifier
            .padding(horizontal = WpMetrics.ScreenMargin)
            .clip(WpGroupShape)
            .background(Wp.Group)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                WpText("Tandem ${manifest.versionName}", WpType.SubMedium, Wp.Label)
            }
            if (update.phase != UpdatePhase.DOWNLOADING &&
                update.phase != UpdatePhase.VERIFYING &&
                update.phase != UpdatePhase.INSTALLING
            ) {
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
        if (notes.isNotBlank()) {
            var expanded by remember(manifest.versionCode) { mutableStateOf(false) }
            WpText(
                notes,
                WpType.Sub,
                Wp.SecondaryLabel,
                Modifier
                    .padding(top = 6.dp)
                    .fillMaxWidth()
                    .clickableNoRipple { expanded = !expanded },
                maxLines = if (expanded) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
            )
            WpText(
                if (expanded) "Less" else "More",
                WpType.Micro,
                Wp.Accent,
                Modifier
                    .padding(top = 4.dp)
                    .heightIn(min = 28.dp)
                    .clickableNoRipple { expanded = !expanded },
            )
        }
        if (update.phase == UpdatePhase.ERROR) {
            Spacer(Modifier.height(10.dp))
            WpText(
                update.error ?: "The update could not be installed.",
                WpType.Sub,
                Wp.Red,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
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
            UpdatePhase.VERIFYING -> {
                Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Spinner(size = 16.dp)
                    Spacer(Modifier.width(8.dp))
                    WpText("Verifying the download…", WpType.Micro, Wp.SecondaryLabel)
                }
            }
            UpdatePhase.INSTALLING -> WpText(
                "Finish in the Android installer.",
                WpType.Micro,
                Wp.SecondaryLabel,
                Modifier.padding(top = 2.dp),
            )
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
            UpdatePhase.ERROR -> PrimaryButton(
                text = "Try again",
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
