package com.axolet.tandem.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Plain Cupertino-style line icons, drawn as stroked paths instead of pulling in the
 * Material icon set. Drawn white; [androidx.compose.material3.Icon] tint recolors them.
 */
private const val DefaultStroke = 1.8f

// Building the tab bar only needs its four vectors. Build other icons when they are first used.
private fun wpIcon(name: String, block: ImageVector.Builder.() -> Unit): Lazy<ImageVector> = lazy {
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply(block).build()
}

private fun ImageVector.Builder.p(
    strokeW: Float = DefaultStroke,
    filled: Boolean = false,
    block: PathBuilder.() -> Unit,
) {
    path(
        name = "wp-path",
        fill = if (filled) SolidColor(Color.White) else null,
        stroke = if (strokeW > 0f) SolidColor(Color.White) else null,
        strokeLineWidth = strokeW,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
        pathFillType = androidx.compose.ui.graphics.PathFillType.NonZero,
        pathBuilder = block,
    )
}

private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
    val k = r * 0.55228f
    moveTo(cx + r, cy)
    curveTo(cx + r, cy + k, cx + k, cy + r, cx, cy + r)
    curveTo(cx - k, cy + r, cx - r, cy + k, cx - r, cy)
    curveTo(cx - r, cy - k, cx - k, cy - r, cx, cy - r)
    curveTo(cx + k, cy - r, cx + r, cy - k, cx + r, cy)
    close()
}

private fun PathBuilder.bookmark() {
    moveTo(6f, 4f)
    quadTo(6f, 3f, 7f, 3f)
    lineTo(17f, 3f)
    quadTo(18f, 3f, 18f, 4f)
    lineTo(18f, 21f)
    lineTo(12f, 17f)
    lineTo(6f, 21f)
    close()
}

object WpIcons {
    val Photo: ImageVector by wpIcon("wp-photo") {
        p {
            moveTo(5f, 3f); lineTo(19f, 3f); quadTo(21f, 3f, 21f, 5f)
            lineTo(21f, 19f); quadTo(21f, 21f, 19f, 21f)
            lineTo(5f, 21f); quadTo(3f, 21f, 3f, 19f)
            lineTo(3f, 5f); quadTo(3f, 3f, 5f, 3f); close()
            moveTo(3f, 17f); lineTo(9f, 11f); lineTo(14f, 16f)
            moveTo(12f, 14f); lineTo(16f, 10f); lineTo(21f, 15f)
        }
    }

    /** Compass, for the Discover tab. */
    val Discover: ImageVector by wpIcon("wp-discover") {
        p { circle(12f, 12f, 8.25f) }
        p(filled = true, strokeW = 1.2f) {
            moveTo(14.8f, 9.2f)
            lineTo(10.1f, 10.1f)
            lineTo(9.2f, 14.8f)
            lineTo(13.9f, 13.9f)
            close()
        }
    }

    val Search: ImageVector by wpIcon("wp-search") {
        p { circle(11f, 11f, 6.5f) }
        p { moveTo(16.1f, 16.1f); lineTo(20.2f, 20.2f) }
    }

    /** Two people, for the Together tab. */
    val Together: ImageVector by wpIcon("wp-together") {
        p { circle(9.4f, 8.2f, 3.2f) }
        p {
            moveTo(4.1f, 18.6f)
            curveTo(4.1f, 15.1f, 6.3f, 12.9f, 9.4f, 12.9f)
            curveTo(12.5f, 12.9f, 14.7f, 15.1f, 14.7f, 18.6f)
        }
        p { circle(16.4f, 8.4f, 2.7f) }
        p {
            moveTo(16.9f, 13.0f)
            curveTo(19.5f, 13.5f, 21.3f, 15.5f, 21.3f, 18.6f)
        }
    }

    /** Horizontal sliders, for the Settings tab. */
    val Settings: ImageVector by wpIcon("wp-settings") {
        p { moveTo(4f, 6.5f); lineTo(20f, 6.5f) }
        p { moveTo(4f, 12f); lineTo(20f, 12f) }
        p { moveTo(4f, 17.5f); lineTo(20f, 17.5f) }
        p(filled = true, strokeW = 0f) { circle(9.5f, 6.5f, 2.1f) }
        p(filled = true, strokeW = 0f) { circle(15f, 12f, 2.1f) }
        p(filled = true, strokeW = 0f) { circle(7.5f, 17.5f, 2.1f) }
    }

    val ChevronLeft: ImageVector by wpIcon("wp-chevron-left") {
        p(strokeW = 2.2f) {
            moveTo(14.6f, 4.8f)
            lineTo(7.6f, 12f)
            lineTo(14.6f, 19.2f)
        }
    }

    val ChevronRight: ImageVector by wpIcon("wp-chevron-right") {
        p(strokeW = 2.2f) {
            moveTo(9.4f, 4.8f)
            lineTo(16.4f, 12f)
            lineTo(9.4f, 19.2f)
        }
    }

    val ChevronUp: ImageVector by wpIcon("wp-chevron-up") {
        p(strokeW = 2f) {
            moveTo(5.2f, 14.6f)
            lineTo(12f, 7.8f)
            lineTo(18.8f, 14.6f)
        }
    }

    val ChevronDown: ImageVector by wpIcon("wp-chevron-down") {
        p(strokeW = 2f) {
            moveTo(5.2f, 9.4f)
            lineTo(12f, 16.2f)
            lineTo(18.8f, 9.4f)
        }
    }

    val Play: ImageVector by wpIcon("wp-play") {
        p(filled = true, strokeW = 2.4f) {
            moveTo(8.4f, 5.8f)
            lineTo(18.4f, 12f)
            lineTo(8.4f, 18.2f)
            close()
        }
    }

    val Info: ImageVector by wpIcon("wp-info") {
        p { circle(12f, 12f, 8.25f) }
        p { moveTo(12f, 11f); lineTo(12f, 16.25f) }
        p(filled = true, strokeW = 0f) { circle(12f, 8.25f, 1f) }
    }

    val Pause: ImageVector by wpIcon("wp-pause") {
        p(filled = true, strokeW = 2.4f) {
            moveTo(8.2f, 5.9f)
            lineTo(10.4f, 5.9f)
            lineTo(10.4f, 18.1f)
            lineTo(8.2f, 18.1f)
            close()
            moveTo(13.6f, 5.9f)
            lineTo(15.8f, 5.9f)
            lineTo(15.8f, 18.1f)
            lineTo(13.6f, 18.1f)
            close()
        }
    }

    /** Circular arrow sweeping over the top toward the left, with a "15" numeral overlay. */
    val Back15: ImageVector by wpIcon("wp-back-15") {
        p {
            // Open at the top; the arrowhead sits on the arc end and follows its tangent.
            moveTo(10.2f, 6.2f)
            curveTo(6.2f, 7.4f, 4.2f, 11.3f, 5.4f, 15.3f)
            curveTo(6.8f, 19.6f, 11.4f, 21.4f, 15.6f, 20f)
            curveTo(18.6f, 19f, 20.6f, 16.2f, 20.4f, 13f)
            moveTo(12.6f, 4.3f)
            lineTo(10.2f, 6.2f)
            lineTo(12.7f, 8.1f)
        }
    }

    val Fwd15: ImageVector by wpIcon("wp-fwd-15") {
        p {
            moveTo(13.8f, 6.2f)
            curveTo(17.8f, 7.4f, 19.8f, 11.3f, 18.6f, 15.3f)
            curveTo(17.2f, 19.6f, 12.6f, 21.4f, 8.4f, 20f)
            curveTo(5.4f, 19f, 3.4f, 16.2f, 3.6f, 13f)
            moveTo(11.4f, 4.3f)
            lineTo(13.8f, 6.2f)
            lineTo(11.3f, 8.1f)
        }
    }

    /** Previous episode: a filled triangle against a stop bar. */
    val EpisodePrev: ImageVector by wpIcon("wp-episode-prev") {
        p(filled = true, strokeW = 0f) {
            moveTo(5.4f, 5.8f)
            lineTo(7.6f, 5.8f)
            lineTo(7.6f, 18.2f)
            lineTo(5.4f, 18.2f)
            close()
            moveTo(18.6f, 5.6f)
            lineTo(18.6f, 18.4f)
            lineTo(8.4f, 12f)
            close()
        }
    }

    /** Next episode, mirrored. */
    val EpisodeNext: ImageVector by wpIcon("wp-episode-next") {
        p(filled = true, strokeW = 0f) {
            moveTo(16.4f, 5.8f)
            lineTo(18.6f, 5.8f)
            lineTo(18.6f, 18.2f)
            lineTo(16.4f, 18.2f)
            close()
            moveTo(5.4f, 5.6f)
            lineTo(15.6f, 12f)
            lineTo(5.4f, 18.4f)
            close()
        }
    }


    /** Globe, for the network cache. */
    val Globe: ImageVector by wpIcon("wp-globe") {
        p {
            circle(12f, 12f, 8.2f)
            moveTo(3.9f, 9.2f)
            lineTo(20.1f, 9.2f)
            moveTo(3.9f, 14.8f)
            lineTo(20.1f, 14.8f)
            moveTo(12f, 3.8f)
            curveTo(9.1f, 7.4f, 9.1f, 16.6f, 12f, 20.2f)
            moveTo(12f, 3.8f)
            curveTo(14.9f, 7.4f, 14.9f, 16.6f, 12f, 20.2f)
        }
    }

    /** Arrow into a tray, for a downloaded update. */
    val Download: ImageVector by wpIcon("wp-download") {
        p {
            moveTo(12f, 4.4f)
            lineTo(12f, 14.8f)
            moveTo(8.2f, 11.2f)
            lineTo(12f, 15f)
            lineTo(15.8f, 11.2f)
            moveTo(5f, 18.8f)
            lineTo(19f, 18.8f)
        }
    }

    /** Rounded rect with subtitle lines, for the tracks button. */
    val Subtitles: ImageVector by wpIcon("wp-subtitles") {
        p {
            moveTo(6.4f, 5.6f)
            lineTo(17.6f, 5.6f)
            curveTo(19f, 5.6f, 20.2f, 6.8f, 20.2f, 8.2f)
            lineTo(20.2f, 15.8f)
            curveTo(20.2f, 17.2f, 19f, 18.4f, 17.6f, 18.4f)
            lineTo(6.4f, 18.4f)
            curveTo(5f, 18.4f, 3.8f, 17.2f, 3.8f, 15.8f)
            lineTo(3.8f, 8.2f)
            curveTo(3.8f, 6.8f, 5f, 5.6f, 6.4f, 5.6f)
            close()
            moveTo(7f, 12.2f)
            lineTo(12.2f, 12.2f)
            moveTo(14.4f, 12.2f)
            lineTo(17f, 12.2f)
            moveTo(7f, 15.2f)
            lineTo(9.5f, 15.2f)
            moveTo(11.7f, 15.2f)
            lineTo(17f, 15.2f)
        }
    }

    /** Speaker with sound waves, for the audio track button. */
    val Audio: ImageVector by wpIcon("wp-audio") {
        p {
            moveTo(4.2f, 9.6f)
            lineTo(7.2f, 9.6f)
            lineTo(11.4f, 6.2f)
            lineTo(11.4f, 17.8f)
            lineTo(7.2f, 14.4f)
            lineTo(4.2f, 14.4f)
            close()
        }
        p {
            moveTo(14.6f, 9.4f)
            curveTo(15.6f, 10.4f, 15.6f, 13.6f, 14.6f, 14.6f)
            moveTo(17.4f, 7.2f)
            curveTo(19.4f, 9.2f, 19.4f, 14.8f, 17.4f, 16.8f)
        }
    }

    /** Stacked layers, for switching the stream source. */
    val Layers: ImageVector by wpIcon("wp-layers") {
        p {
            moveTo(12f, 4.4f)
            lineTo(20.2f, 8.6f)
            lineTo(12f, 12.8f)
            lineTo(3.8f, 8.6f)
            close()
            moveTo(3.8f, 12.4f)
            lineTo(12f, 16.6f)
            lineTo(20.2f, 12.4f)
            moveTo(3.8f, 16.2f)
            lineTo(12f, 20.4f)
            lineTo(20.2f, 16.2f)
        }
    }

    /** Four corner brackets, for cycling the video resize mode. */
    val Aspect: ImageVector by wpIcon("wp-aspect") {
        p {
            moveTo(9.2f, 4.6f)
            lineTo(4.6f, 4.6f)
            lineTo(4.6f, 9.2f)
            moveTo(14.8f, 4.6f)
            lineTo(19.4f, 4.6f)
            lineTo(19.4f, 9.2f)
            moveTo(19.4f, 14.8f)
            lineTo(19.4f, 19.4f)
            lineTo(14.8f, 19.4f)
            moveTo(9.2f, 19.4f)
            lineTo(4.6f, 19.4f)
            lineTo(4.6f, 14.8f)
        }
    }

    val Check: ImageVector by wpIcon("wp-check") {
        p(strokeW = 2.2f) {
            moveTo(5f, 12.8f)
            lineTo(9.8f, 17.4f)
            lineTo(19f, 6.8f)
        }
    }

    /** iOS share: arrow out of an open box. */
    val Share: ImageVector by wpIcon("wp-share") {
        p {
            moveTo(9.6f, 7.2f)
            lineTo(7.6f, 7.2f)
            curveTo(6.4f, 7.2f, 5.5f, 8.1f, 5.5f, 9.3f)
            lineTo(5.5f, 17.7f)
            curveTo(5.5f, 18.9f, 6.4f, 19.8f, 7.6f, 19.8f)
            lineTo(16.4f, 19.8f)
            curveTo(17.6f, 19.8f, 18.5f, 18.9f, 18.5f, 17.7f)
            lineTo(18.5f, 9.3f)
            curveTo(18.5f, 8.1f, 17.6f, 7.2f, 16.4f, 7.2f)
            lineTo(14.4f, 7.2f)
            moveTo(12f, 13.2f)
            lineTo(12f, 3.8f)
            moveTo(9.2f, 6.4f)
            lineTo(12f, 3.6f)
            lineTo(14.8f, 6.4f)
        }
    }

    /** Two stacked rounded rects, for copy-link. */
    val Copy: ImageVector by wpIcon("wp-copy") {
        p {
            moveTo(15.8f, 6.4f)
            lineTo(8f, 6.4f)
            curveTo(6.9f, 6.4f, 6f, 7.3f, 6f, 8.4f)
            lineTo(6f, 15.6f)
            moveTo(11.2f, 9.6f)
            lineTo(16.8f, 9.6f)
            curveTo(17.9f, 9.6f, 18.8f, 10.5f, 18.8f, 11.6f)
            lineTo(18.8f, 17.4f)
            curveTo(18.8f, 18.5f, 17.9f, 19.4f, 16.8f, 19.4f)
            lineTo(11.2f, 19.4f)
            curveTo(10.1f, 19.4f, 9.2f, 18.5f, 9.2f, 17.4f)
            lineTo(9.2f, 11.6f)
            curveTo(9.2f, 10.5f, 10.1f, 9.6f, 11.2f, 9.6f)
            close()
        }
    }

    val Link: ImageVector by wpIcon("wp-link") {
        p {
            moveTo(10f, 7.7f)
            lineTo(12.4f, 5.3f)
            curveTo(14.1f, 3.6f, 16.9f, 3.6f, 18.6f, 5.3f)
            curveTo(20.3f, 7f, 20.3f, 9.8f, 18.6f, 11.5f)
            lineTo(16.2f, 13.9f)
            moveTo(7.8f, 10.1f)
            lineTo(5.4f, 12.5f)
            curveTo(3.7f, 14.2f, 3.7f, 17f, 5.4f, 18.7f)
            curveTo(7.1f, 20.4f, 9.9f, 20.4f, 11.6f, 18.7f)
            lineTo(14f, 16.3f)
            moveTo(8.7f, 15.3f)
            lineTo(15.3f, 8.7f)
        }
    }

    val Flashlight: ImageVector by wpIcon("wp-flashlight") {
        p {
            moveTo(7f, 3f)
            lineTo(17f, 3f)
            lineTo(17f, 8f)
            lineTo(14.5f, 11f)
            lineTo(14.5f, 20f)
            quadTo(14.5f, 21f, 13.5f, 21f)
            lineTo(10.5f, 21f)
            quadTo(9.5f, 21f, 9.5f, 20f)
            lineTo(9.5f, 11f)
            lineTo(7f, 8f)
            close()
            moveTo(7f, 7f)
            lineTo(17f, 7f)
        }
    }

    val Qr: ImageVector by wpIcon("wp-qr") {
        // three finder squares
        p {
            moveTo(4.2f, 7f); lineTo(4.2f, 4.2f); lineTo(7f, 4.2f); lineTo(7f, 7f); close()
            moveTo(17f, 4.2f); lineTo(19.8f, 4.2f); lineTo(19.8f, 7f); lineTo(17f, 7f); close()
            moveTo(4.2f, 17f); lineTo(4.2f, 19.8f); lineTo(7f, 19.8f); lineTo(7f, 17f); close()
        }
        p(filled = true, strokeW = 0f) { circle(5.6f, 5.6f, 0.95f) }
        p(filled = true, strokeW = 0f) { circle(18.4f, 5.6f, 0.95f) }
        p(filled = true, strokeW = 0f) { circle(5.6f, 18.4f, 0.95f) }
        // data dots
        val dots = listOf(
            10.2f to 4.6f, 13.4f to 4.8f, 9.9f to 7.7f, 12.9f to 9.4f,
            16.2f to 10.5f, 10.1f to 12.4f, 14.3f to 13.6f, 16.5f to 14.7f,
            9.7f to 15.4f, 13.1f to 16.8f, 16.7f to 18.2f, 4.5f to 10.3f,
            6.3f to 12.9f, 4.7f to 13.9f, 6.4f to 15.1f,
        )
        dots.forEach { (x, y) ->
            p(filled = true, strokeW = 0f) {
                moveTo(x, y)
                lineTo(x + 1.5f, y)
                lineTo(x + 1.5f, y + 1.5f)
                lineTo(x, y + 1.5f)
                close()
            }
        }
    }

    val Plus: ImageVector by wpIcon("wp-plus") {
        p(strokeW = 2f) {
            moveTo(12f, 5.4f)
            lineTo(12f, 18.6f)
            moveTo(5.4f, 12f)
            lineTo(18.6f, 12f)
        }
    }

    val ArrowUpRight: ImageVector by wpIcon("wp-arrow-up-right") {
        p {
            moveTo(9.2f, 5.4f)
            lineTo(18.6f, 5.4f)
            lineTo(18.6f, 14.8f)
            moveTo(18.6f, 5.4f)
            lineTo(5.6f, 18.4f)
        }
    }

    /** Small cross, for dismissing the update card. */
    val Xmark: ImageVector by wpIcon("wp-xmark") {
        p(strokeW = 2f) {
            moveTo(7f, 7f)
            lineTo(17f, 17f)
            moveTo(17f, 7f)
            lineTo(7f, 17f)
        }
    }

    val Person: ImageVector by wpIcon("wp-person") {
        p { circle(12f, 8.2f, 3.4f) }
        p {
            moveTo(5.2f, 19f)
            curveTo(5.2f, 15.2f, 8.2f, 13.4f, 12f, 13.4f)
            curveTo(15.8f, 13.4f, 18.8f, 15.2f, 18.8f, 19f)
        }
    }

    /** Rounded die with five pips, for the random-name button. */
    val Dice: ImageVector by wpIcon("wp-dice") {
        p(strokeW = 1.7f) {
            moveTo(7.5f, 3.6f)
            lineTo(16.5f, 3.6f)
            quadTo(20.4f, 3.6f, 20.4f, 7.5f)
            lineTo(20.4f, 16.5f)
            quadTo(20.4f, 20.4f, 16.5f, 20.4f)
            lineTo(7.5f, 20.4f)
            quadTo(3.6f, 20.4f, 3.6f, 16.5f)
            lineTo(3.6f, 7.5f)
            quadTo(3.6f, 3.6f, 7.5f, 3.6f)
            close()
        }
        p(filled = true, strokeW = 0f) {
            circle(8.6f, 8.6f, 1.25f)
            circle(15.4f, 8.6f, 1.25f)
            circle(12f, 12f, 1.25f)
            circle(8.6f, 15.4f, 1.25f)
            circle(15.4f, 15.4f, 1.25f)
        }
    }

    val Bookmark: ImageVector by wpIcon("wp-bookmark") { p { bookmark() } }

    val BookmarkFill: ImageVector by wpIcon("wp-bookmark-fill") {
        p(filled = true, strokeW = 0f) { bookmark() }
    }

    val Trailer: ImageVector by wpIcon("wp-trailer") {
        p {
            moveTo(4f, 10f)
            lineTo(20f, 10f)
            lineTo(20f, 20f)
            lineTo(4f, 20f)
            close()
            moveTo(4f, 10f)
            lineTo(2.8f, 6f)
            lineTo(18.2f, 1.8f)
            lineTo(19.4f, 5.8f)
            close()
            moveTo(7.5f, 4.7f)
            lineTo(10.2f, 7.9f)
            moveTo(13f, 3.2f)
            lineTo(15.7f, 6.4f)
            moveTo(8f, 14f)
            lineTo(16f, 14f)
        }
    }

    /** Cloud, for the Stremio account library source. */
    val Cloud: ImageVector by wpIcon("wp-cloud") {
        p {
            moveTo(7.4f, 18f)
            curveTo(4.7f, 18f, 3f, 16.2f, 3f, 14f)
            curveTo(3f, 11.8f, 4.8f, 10.1f, 7f, 10.2f)
            curveTo(7.5f, 7.5f, 9.6f, 6.1f, 12f, 6.1f)
            curveTo(14.9f, 6.1f, 17f, 8.1f, 17.3f, 10.7f)
            curveTo(19.5f, 10.8f, 21f, 12.3f, 21f, 14.4f)
            curveTo(21f, 16.4f, 19.4f, 18f, 17.2f, 18f)
            close()
        }
    }

    /** Three shrinking lines with a down arrow, for the library sort control. */
    val Sort: ImageVector by wpIcon("wp-sort") {
        p {
            moveTo(3.8f, 6.6f)
            lineTo(13.8f, 6.6f)
            moveTo(3.8f, 12f)
            lineTo(10.8f, 12f)
            moveTo(3.8f, 17.4f)
            lineTo(7.8f, 17.4f)
            moveTo(17.2f, 6.2f)
            lineTo(17.2f, 17.4f)
            moveTo(14.2f, 14.4f)
            lineTo(17.2f, 17.7f)
            lineTo(20.2f, 14.4f)
        }
    }

    /** Trash can, for removing a title from the library. */
    val Trash: ImageVector by wpIcon("wp-trash") {
        p {
            moveTo(5.2f, 7.1f)
            lineTo(18.8f, 7.1f)
            moveTo(9.4f, 7.1f)
            lineTo(9.4f, 4.9f)
            lineTo(14.6f, 4.9f)
            lineTo(14.6f, 7.1f)
            moveTo(7.1f, 7.1f)
            lineTo(8.1f, 19.3f)
            quadTo(8.2f, 20.3f, 9.2f, 20.3f)
            lineTo(14.8f, 20.3f)
            quadTo(15.8f, 20.3f, 15.9f, 19.3f)
            lineTo(16.9f, 7.1f)
            moveTo(10.7f, 10.4f)
            lineTo(10.7f, 17.1f)
            moveTo(13.3f, 10.4f)
            lineTo(13.3f, 17.1f)
        }
    }

    /** Backspace outline, for the TV code keypad. */
    val Backspace: ImageVector by wpIcon("wp-backspace") {
        p {
            moveTo(9.2f, 5f)
            lineTo(20f, 5f)
            quadTo(21f, 5f, 21f, 6f)
            lineTo(21f, 18f)
            quadTo(21f, 19f, 20f, 19f)
            lineTo(9.2f, 19f)
            lineTo(3f, 12f)
            close()
            moveTo(11.4f, 9.4f)
            lineTo(16.6f, 14.6f)
            moveTo(16.6f, 9.4f)
            lineTo(11.4f, 14.6f)
        }
    }
}
