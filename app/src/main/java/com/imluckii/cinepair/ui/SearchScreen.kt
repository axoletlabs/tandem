package com.imluckii.cinepair.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.imluckii.cinepair.data.MediaItem
import kotlinx.coroutines.delay

@Composable
fun SearchScreen(model: CinepairModel, state: UiState) {
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var handledFocus by remember { mutableIntStateOf(state.searchFocus) }

    // A second tap on the Search tab asks for the field and the keyboard.
    LaunchedEffect(state.searchFocus) {
        if (state.searchFocus > 0 && state.searchFocus != handledFocus) {
            handledFocus = state.searchFocus
            delay(120)
            runCatching { focusRequester.requestFocus() }
            keyboard?.show()
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .imePadding(),
    ) {
        LargeTitle("Search", Modifier.padding(top = 8.dp, bottom = 12.dp))
        SearchField(
            value = state.query,
            onValueChange = model::search,
            modifier = Modifier.padding(horizontal = WpMetrics.ScreenMargin),
            focusRequester = focusRequester,
        )
        if (state.requestingTitle) {
            WpText(
                "Pick a title to ask the host to play it.",
                WpType.Sub,
                Wp.Accent,
                Modifier.padding(horizontal = WpMetrics.ScreenMargin, vertical = 8.dp),
            )
        }

        when {
            state.query.isBlank() -> SearchHint()
            state.searching && state.searchResults.isEmpty() -> Box(
                Modifier.fillMaxWidth().padding(top = 48.dp),
                contentAlignment = Alignment.Center,
            ) { Spinner(size = 24.dp) }
            state.searchError != null && state.searchResults.isEmpty() -> StateMessage(
                message = state.searchError ?: "Search failed.",
                actionLabel = "Try again",
                onAction = { model.search(state.query) },
            )
            state.searchResults.isEmpty() && !state.searching -> StateMessage(
                message = "No results for \"${state.query}\". Check the spelling or try a shorter phrase.",
            )
            else -> ResultsGrid(state.searchResults, onOpen = model::openMedia)
        }
    }
}

@Composable
private fun SearchHint() {
    Column(Modifier.fillMaxWidth().padding(top = 64.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        WpText("Find movies and series to watch.", WpType.Sub, Wp.SecondaryLabel)
        WpText(
            "Search across movies and series.",
            WpType.Micro,
            Wp.SecondaryLabel,
            Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun ResultsGrid(results: List<MediaItem>, onOpen: (MediaItem) -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = WpMetrics.ScreenMargin,
            end = WpMetrics.ScreenMargin,
            top = 18.dp,
            bottom = rememberTabBarPadding().calculateBottomPadding(),
        ),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        items(results, key = { it.id }) { item ->
            Column {
                PosterCell(item, onClick = { onOpen(item) })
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
