package com.axolet.tandem.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.SubcomposeAsyncImage
import com.axolet.tandem.update.changelogHistory
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val BANNER_ASSETS = "changelog/banners"

/**
 * The model a pager page should draw, or null when a failed banner has already shrunk the list.
 * Reading [images] directly by index threw IndexOutOfBoundsException when the list shrank under
 * a page that Compose had already composed.
 */
internal fun bannerAt(images: List<String>, page: Int): String? = images.getOrNull(page)

/** Drop one failed banner. Duplicates are removed together, which keeps the page count honest. */
internal fun withoutBanner(images: List<String>, failed: String): List<String> =
    images.filterNot { it == failed }

/** Keep the pager's current page inside the list after it shrinks, including down to one image. */
internal fun clampedBannerPage(current: Int, size: Int): Int =
    if (size <= 0) 0 else current.coerceIn(0, size - 1)


internal data class ChangelogAssets(val releases: List<ChangelogEntry>, val banners: Map<String, List<String>>) {
    fun bannersFor(version: String): List<String> = banners[version].orEmpty()
}

@Composable
internal fun rememberChangelog(): ChangelogAssets? {
    val assets = LocalContext.current.assets
    val changelog by produceState<ChangelogAssets?>(null, assets) {
        value = withContext(Dispatchers.IO) {
            val releases = try {
                assets.open("CHANGELOG.md").bufferedReader().use { changelogEntries(changelogHistory(it.readText())) }
            } catch (_: IOException) {
                emptyList()
            }
            val banners = try {
                assets.list(BANNER_ASSETS).orEmpty().associateWith { version ->
                    val folder = "$BANNER_ASSETS/$version"
                    assets.list(folder).orEmpty().sorted().map { "file:///android_asset/$folder/$it" }
                }
            } catch (_: IOException) {
                emptyMap()
            }
            ChangelogAssets(releases, banners)
        }
    }
    return changelog
}

internal fun earlierReleases(releases: List<ChangelogEntry>, offeredVersion: String?): List<ChangelogEntry> =
    if (offeredVersion == null || offeredVersion == releases.firstOrNull()?.version) releases.drop(1) else releases

@Composable
internal fun ReleaseDetail(label: String, summary: ReleaseCopy?, banners: List<String>, compact: Boolean) {
    WpText(label, WpType.Micro, Wp.SecondaryLabel)
    Spacer(Modifier.height(6.dp))
    ReleaseBanners(banners, spaceAfter = 12.dp)
    if (summary == null) {
        WpText("No notes for this release.", WpType.Sub, Wp.SecondaryLabel)
        return
    }
    WpText(summary.headline, WpType.RailTitle, modifier = Modifier.semantics { heading() })
    val notes = if (compact) summary.notes.take(3) else summary.notes
    if (notes.isNotEmpty()) {
        Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            notes.forEach { note ->
                Row(Modifier.fillMaxWidth()) {
                    WpText("•", WpType.Sub, Wp.SecondaryLabel, Modifier.width(16.dp).alignByBaseline().clearAndSetSemantics {})
                    WpText(note.text, WpType.Sub, modifier = Modifier.weight(1f).alignByBaseline())
                }
            }
        }
    }
}

@Composable
internal fun ReleaseBanners(models: List<String>, spaceAfter: Dp) {
    var images by remember(models) { mutableStateOf(models) }
    val first = images.firstOrNull() ?: return
    val loader = SingletonImageLoader.get(LocalContext.current)
    // Keep the first painter loaded so subsequent pages cannot resize the sheet.
    key(first) {
        SubcomposeAsyncImage(
            model = first,
            imageLoader = loader,
            contentDescription = null,
            modifier = Modifier.fillMaxWidth(),
            contentScale = ContentScale.Fit,
            loading = { Spacer(Modifier.padding(bottom = spaceAfter).fillMaxWidth().aspectRatio(16f / 9f)) },
            onError = { images = withoutBanner(images, first) },
            error = {},
            success = { state ->
                val size = state.painter.intrinsicSize
                val aspect = if (size != Size.Unspecified && size.width > 0 && size.height > 0) {
                    size.width / size.height
                } else {
                    16f / 9f
                }
                val frame = Modifier.fillMaxWidth().aspectRatio(aspect).clip(WpGroupShape)
                Column(Modifier.padding(bottom = spaceAfter), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (images.size == 1) {
                        Image(state.painter, contentDescription = null, modifier = frame)
                    } else {
                        val pager = rememberPagerState(pageCount = { images.size })
                        // A page can be composed just before a failed image shrinks the list.
                        LaunchedEffect(pager, images.size) {
                            if (images.isNotEmpty() && clampedBannerPage(pager.currentPage, images.size) != pager.currentPage) {
                                pager.scrollToPage(clampedBannerPage(pager.currentPage, images.size))
                            }
                        }
                        HorizontalPager(state = pager, modifier = frame, pageSpacing = 8.dp) { page ->
                            val model = bannerAt(images, page) ?: return@HorizontalPager
                            if (page == 0) {
                                Image(state.painter, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            } else {
                                AsyncImage(
                                    model = model,
                                    imageLoader = loader,
                                    contentDescription = null,
                                    modifier = Modifier.fillMaxSize(),
                                    contentScale = ContentScale.Crop,
                                    onError = { images = withoutBanner(images, model) },
                                )
                            }
                        }
                        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            repeat(images.size) { page ->
                                val color = if (pager.currentPage == page) Wp.Accent else Wp.Separator
                                Spacer(Modifier.size(6.dp).background(color, CircleShape))
                            }
                        }
                    }
                }
            },
        )
    }
}

@Composable
internal fun ArchiveRow(release: ChangelogEntry, onClick: () -> Unit) {
    val title = release.copy?.headline ?: release.notes.firstOrNull()?.text
    GroupRow(onClick = onClick, contentPadding = 0.dp) {
        WpText(title ?: release.label, WpType.Body, modifier = Modifier.weight(1f).padding(vertical = 10.dp))
        if (title != null) {
            Spacer(Modifier.width(12.dp))
            WpText(release.version, WpType.Micro, Wp.SecondaryLabel)
        }
        Spacer(Modifier.width(8.dp))
        ArchiveChevron()
    }
}

@Composable
internal fun ArchiveChevron() {
    val chevron = if (LocalLayoutDirection.current == LayoutDirection.Ltr) WpIcons.ChevronRight else WpIcons.ChevronLeft
    Icon(chevron, contentDescription = null, tint = Wp.SecondaryLabel, modifier = Modifier.size(16.dp))
}
