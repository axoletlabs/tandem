package com.axolet.tandem.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.axolet.tandem.data.MediaItem
import com.axolet.tandem.data.cleanSearchInput
import kotlinx.coroutines.delay

@Composable
fun SearchScreen(model: TandemModel, state: UiState) {
    val layout = LocalTandemLayout.current
    val tv = layout.tv
    val bridge = LocalTvFocusBridge.current
    val compactHeader = layout.wide && layout.short
    val localFocusRequester = remember { FocusRequester() }
    val focusRequester = if (tv && bridge != null) bridge.contentFocus else localFocusRequester
    val keyboard = LocalSoftwareKeyboardController.current
    var handledFocus by remember { mutableIntStateOf(state.searchFocus) }
    var typeFilter by rememberSaveable { mutableIntStateOf(0) }
    val displayedResults = remember(state.searchResults, typeFilter, tv) {
        if (!tv || typeFilter == 0) {
            state.searchResults
        } else if (typeFilter == 1) {
            state.searchResults.filter { it.type != "series" }
        } else {
            state.searchResults.filter { it.type == "series" }
        }
    }

    // A second tap on the Search tab asks for the field and the keyboard.
    LaunchedEffect(state.searchFocus) {
        if (TV_FOCUS_LOG) android.util.Log.d(TV_FOCUS_TAG, "search focus effect: searchFocus=${state.searchFocus} handled=$handledFocus")
        if (state.searchFocus > 0 && state.searchFocus != handledFocus) {
            handledFocus = state.searchFocus
            delay(120)
            focusRequester.safeRequestFocus()
            keyboard?.show()
        }
    }

    val startPadding = if (tv) layout.contentGutter else WpMetrics.ScreenMargin
    val endPadding = if (tv) layout.screenGutter else WpMetrics.ScreenMargin
    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .imePadding(),
    ) {
        if (!compactHeader) {
            LargeTitle(
                "Search",
                Modifier.padding(
                    start = if (tv) startPadding - WpMetrics.ScreenMargin else 0.dp,
                    top = if (tv) layout.overscanVertical else 8.dp,
                    bottom = 12.dp,
                ),
            )
        }
        Row(
            Modifier.fillMaxWidth()
                .padding(start = startPadding, end = endPadding)
                .padding(top = if (compactHeader) 8.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (compactHeader) WpText("Search", WpType.RailTitle, Wp.Label)
            SearchField(
                value = state.query,
                onValueChange = model::search,
                modifier = Modifier
                    .widthIn(max = if (tv) 620.dp else 540.dp)
                    .fillMaxWidth()
                    .tvLeaveFieldOnDown()
                    .tvLeftToRail(enabled = state.query.isEmpty()),
                focusRequester = focusRequester,
                onSubmit = {
                    keyboard?.hide()
                    if (state.searchError != null) model.search(state.query)
                },
            )
        }
        if (tv && state.searchResults.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            Segmented(
                options = listOf("All", "Movies", "Series"),
                selected = typeFilter,
                onSelect = { typeFilter = it },
                modifier = Modifier
                    .padding(start = startPadding, end = endPadding)
                    .widthIn(max = 420.dp)
                    .fillMaxWidth(),
                accent = true,
            )
        }
        if (state.requestingTitle) {
            WpText(
                "Pick a title to ask the host to play it.",
                WpType.Sub,
                Wp.Accent,
                Modifier.padding(start = startPadding, end = endPadding, top = 8.dp, bottom = 8.dp),
            )
        }

        Box(Modifier.fillMaxSize().clipToBounds()) {
            ResultsGrid(displayedResults, onOpen = model::openMedia)
            SearchFeedback(state, onRetry = { model.search(state.query) })
        }
    }
}

private enum class SearchFeedback { PROMPT, WAITING, LOADING, FAILED, EMPTY }

@Composable
private fun SearchFeedback(state: UiState, onRetry: () -> Unit) {
    val waiting = state.searching && state.searchResults.isEmpty()
    var showSpinner by remember { mutableStateOf(false) }
    LaunchedEffect(waiting) {
        showSpinner = false
        if (waiting) {
            delay(240)
            showSpinner = true
        }
    }
    val feedback = when {
        cleanSearchInput(state.query).length < 2 -> SearchFeedback.PROMPT
        state.searchResults.isNotEmpty() -> SearchFeedback.WAITING
        waiting -> if (showSpinner) SearchFeedback.LOADING else SearchFeedback.WAITING
        state.searchError != null -> SearchFeedback.FAILED
        else -> SearchFeedback.EMPTY
    }
    Crossfade(feedback, animationSpec = tween(130), label = "Search feedback") { current ->
        when (current) {
            SearchFeedback.PROMPT -> Box(
                Modifier.fillMaxWidth().padding(top = 64.dp),
                contentAlignment = Alignment.Center,
            ) {
                WpText("Find movies and series to watch.", WpType.Sub, Wp.SecondaryLabel)
            }
            SearchFeedback.LOADING -> Box(
                Modifier.fillMaxWidth().padding(top = 48.dp),
                contentAlignment = Alignment.Center,
            ) {
                Spinner(size = 24.dp)
            }
            SearchFeedback.FAILED -> StateMessage(
                message = state.searchError ?: "Search failed.",
                actionLabel = "Try again",
                onAction = onRetry,
            )
            SearchFeedback.EMPTY -> StateMessage("No results. Check the spelling or try a shorter phrase.")
            SearchFeedback.WAITING -> Unit
        }
    }
}

@Composable
internal fun ResultsGrid(results: List<MediaItem>, onOpen: (MediaItem) -> Unit) {
    val listState = rememberLazyGridState()
    val lastResults = remember { mutableStateOf(results) }
    SideEffect {
        val previous = lastResults.value
        if (previous != results) {
            lastResults.value = results
            // Hold the top of the grid in place while the first card moves to another row.
            // A completely new set starts at the top even if the old query was scrolled.
            val newSearch = previous.isEmpty() && results.isNotEmpty()
            if (newSearch || (!listState.canScrollBackward && !listState.isScrollInProgress)) {
                listState.requestScrollToItem(0)
            }
        }
    }
    val layout = LocalTandemLayout.current
    val tv = layout.tv
    LazyVerticalGrid(
        columns = when {
            tv -> GridCells.Adaptive(minSize = 136.dp)
            layout.expanded -> GridCells.Adaptive(minSize = 128.dp)
            layout.wide -> GridCells.Adaptive(minSize = if (layout.width < 600.dp) 88.dp else 104.dp)
            else -> GridCells.Fixed(3)
        },
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = if (tv) layout.contentGutter else WpMetrics.ScreenMargin,
            end = if (tv) layout.screenGutter else WpMetrics.ScreenMargin,
            top = if (tv) 16.dp else 18.dp,
            bottom = if (tv) 40.dp else rememberTabBarPadding().calculateBottomPadding(),
        ),
        horizontalArrangement = Arrangement.spacedBy(if (tv) 20.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(if (tv) 22.dp else 16.dp),
    ) {
        itemsIndexed(results, key = { _, item -> "${item.type}|${item.id}" }) { index, item ->
            Column(
                Modifier.animateItem(
                    fadeInSpec = tween(150),
                    placementSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
                    fadeOutSpec = tween(120),
                ),
            ) {
                PosterCell(
                    item,
                    onClick = { onOpen(item) },
                    modifier = Modifier.tvLeftToRail(enabled = tv && index == 0),
                )
                val meta = listOfNotNull(item.releaseInfo, item.imdbRating?.let { "IMDb $it" })
                if (meta.isNotEmpty()) {
                    Spacer(Modifier.height(2.dp))
                    WpText(
                        meta.joinToString(" · "),
                        WpType.Micro,
                        Wp.SecondaryLabel,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
