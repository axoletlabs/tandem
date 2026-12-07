package com.axolet.tandem.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.axolet.tandem.BuildConfig
import com.axolet.tandem.R

/**
 * What Tandem is, who makes it, and the terms it ships under. One sheet with two pages: the
 * library licences open in place, so Back returns to About instead of leaving the app.
 */
@Composable
fun AboutSheet(onDismiss: () -> Unit) {
    var licences by remember { mutableStateOf(false) }
    // One sheet with two pages. The licences replace About in place, the same way the addon
    // sheet swaps bodies: a second stacked modal sheet could dismiss the wrong one.
    WpSheet(
        onDismiss = onDismiss,
        onBackToParent = if (licences) ({ licences = false }) else null,
    ) { sheet ->
        if (licences) {
            SheetPage {
                SheetTitleRow("Licences", onDismiss = sheet::close, onBack = { licences = false })
                Spacer(Modifier.height(14.dp))
                LicencesBody()
            }
        } else {
            SheetPage {
                SheetTitleRow("About", onDismiss = sheet::close)
                Spacer(Modifier.height(14.dp))
                AboutBody(onOpenLicences = { licences = true })
            }
        }
    }
}

/**
 * Sheet page shell: capped width on tablets, one scroll for the whole page, and the navigation
 * bar inset at the end of the content rather than a fixed gap.
 */
@Composable
private fun ColumnScope.SheetPage(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 520.dp).fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
            content = content,
        )
    }
}

@Composable
private fun AboutBody(onOpenLicences: () -> Unit) {
    val context = LocalContext.current
    Identity()
    WpText(
        "Watch films and shows together with a friend, in perfect sync, from two different screens.",
        WpType.Sub,
        Wp.SecondaryLabel,
        Modifier.padding(horizontal = WpMetrics.GroupTextInset).padding(top = 12.dp),
    )
    Spacer(Modifier.height(22.dp))
    InsetGroup(header = "Links") {
        GroupRow(onClick = { openLink(context, "https://tandem.axolet.com") }) {
            WpText("Website", WpType.Body, Wp.Label, Modifier.weight(1f))
            WpText("tandem.axolet.com", WpType.Body, Wp.SecondaryLabel)
            Spacer(Modifier.width(6.dp))
            Arrow()
        }
        GroupDivider()
        GroupRow(onClick = { openLink(context, "https://github.com/axoletlabs/tandem") }) {
            WpText("Source code", WpType.Body, Wp.Label, Modifier.weight(1f))
            WpText("GitHub", WpType.Body, Wp.SecondaryLabel)
            Spacer(Modifier.width(6.dp))
            Arrow()
        }
    }
    Spacer(Modifier.height(22.dp))
    InsetGroup(
        header = "Licence",
        footer = "Tandem is MIT licensed and will be open sourced. © 2026 Axolet.",
    ) {
        GroupRow(onClick = onOpenLicences) {
            WpText("Open-source licences", WpType.Body, Wp.Label, Modifier.weight(1f))
            Icon(WpIcons.ChevronRight, contentDescription = null, tint = Wp.Tertiary, modifier = Modifier.size(16.dp))
        }
    }
    Spacer(Modifier.height(22.dp))
    WpText(
        "Tandem sends anonymous usage counts: a random install ID, app opens, watch time, " +
            "when a title or a watch-together session starts and ends, and the phone's type " +
            "(make, model, Android version, screen size, language, emulator or not). Never which " +
            "title you watch, your name, your account, or an identifier of your phone.",
        WpType.Micro,
        Wp.SecondaryLabel,
        Modifier.padding(horizontal = WpMetrics.GroupTextInset),
    )
}

/** The external-link mark that says a link leaves the app. */
@Composable
private fun Arrow() {
    Icon(
        WpIcons.ArrowUpRight,
        contentDescription = null,
        tint = Wp.Tertiary,
        modifier = Modifier.size(14.dp),
    )
}

/** The mark, the name and the exact build, the same way the update sheet introduces itself. */
@Composable
private fun Identity() {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = WpMetrics.ScreenMargin),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(64.dp)
                .clip(WpButtonShape)
                .background(colorResource(R.color.tandem_background)),
            contentAlignment = Alignment.Center,
        ) {
            // The launcher foreground carries a transparent margin for adaptive icon masks, so it
            // is drawn larger than the tile and clipped: the mark then fills it like the real icon.
            Image(
                painterResource(R.drawable.tandem_foreground),
                contentDescription = null,
                modifier = Modifier.requiredSize(96.dp),
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            WpText("Tandem", WpType.RailTitle, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(2.dp))
            WpText(
                "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                WpType.Sub,
                Wp.SecondaryLabel,
            )
        }
    }
}

/** One fact per row: the library, then the licence it is used under. */
@Composable
private fun LicencesBody() {
    WpText(
        "Tandem's own code is MIT licensed. The libraries it uses keep their own licences and copyright.",
        WpType.Sub,
        Wp.SecondaryLabel,
        Modifier.padding(horizontal = WpMetrics.GroupTextInset),
    )
    Spacer(Modifier.height(22.dp))
    InsetGroup(
        header = "Libraries",
        footer = "Inter ships under the SIL Open Font License; its full text is bundled with the app.",
    ) {
        libraryLicences.forEachIndexed { index, (name, licence) ->
            if (index > 0) GroupDivider()
            GroupRow {
                WpText(name, WpType.Body, Wp.Label, Modifier.weight(1f))
                Spacer(Modifier.width(12.dp))
                WpText(licence, WpType.Sub, Wp.SecondaryLabel, textAlign = TextAlign.End)
            }
        }
    }
}

/** Name to licence, kept in the order the stack is built on. */
private val libraryLicences = listOf(
    "Inter" to "SIL OFL 1.1",
    "AndroidX" to "Apache 2.0",
    "Jetpack Compose" to "Apache 2.0",
    "Media3 and ExoPlayer" to "Apache 2.0",
    "Guava" to "Apache 2.0",
    "Kotlin, coroutines and serialization" to "Apache 2.0",
    "OkHttp" to "Apache 2.0",
    "Okio" to "Apache 2.0",
    "Coil" to "Apache 2.0",
    "libtorrent4j" to "MIT",
    "libtorrent" to "BSD 3-Clause",
    "ZXing" to "Apache 2.0",
)

/** Browser link; a phone without one leaves the row harmless. */
private fun openLink(context: Context, link: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
    } catch (_: ActivityNotFoundException) {
        // Nothing to open it with; the address stays visible on screen.
    }
}
