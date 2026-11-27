package com.axolet.tandem.ui

import androidx.compose.runtime.Immutable
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Immutable
@Serializable
enum class SubtitleFont(val label: String) {
    SANS("Sans"),
    SERIF("Serif"),
    MONO("Mono"),
}

@Immutable
@Serializable
enum class SubtitleWeight(val label: String) {
    REGULAR("Regular"),
    MEDIUM("Medium"),
    BOLD("Bold"),
}

@Immutable
@Serializable
enum class SubtitleEdge(val label: String) {
    NONE("None"),
    OUTLINE("Outline"),
    SHADOW("Shadow"),
}

@Immutable
@Serializable
enum class SubtitleBackground(val label: String) {
    NONE("None"),
    ROUNDED("Rounded"),
    BAR("Bar"),
}

@Immutable
@Serializable
enum class SubtitlePlacement(val label: String) {
    BOTTOM("Bottom"),
    MIDDLE("Middle"),
    TOP("Top"),
}

@Immutable
@Serializable
enum class SubtitleAlign(val label: String) {
    LEFT("Left"),
    CENTER("Center"),
    RIGHT("Right"),
}

@Immutable
data class SubtitleColorOption(
    val label: String,
    val argb: Long,
)

object SubtitleColors {
    val Text = listOf(
        SubtitleColorOption("White", 0xFFFFFFFFL),
        SubtitleColorOption("Ivory", 0xFFF5EFE0L),
        SubtitleColorOption("Silver", 0xFFC7C7CCL),
        SubtitleColorOption("Yellow", 0xFFFFD60AL),
        SubtitleColorOption("Amber", 0xFFFF9F0AL),
        SubtitleColorOption("Cyan", 0xFF64D2FFL),
        SubtitleColorOption("Mint", 0xFF30D158L),
    )

    val Background = listOf(
        SubtitleColorOption("Black", 0xFF000000L),
        SubtitleColorOption("Graphite", 0xFF1C1C1EL),
        SubtitleColorOption("Slate", 0xFF2B2D36L),
        SubtitleColorOption("Navy", 0xFF0B1D36L),
        SubtitleColorOption("Forest", 0xFF0F2419L),
        SubtitleColorOption("Warm", 0xFF241B12L),
    )

    fun labelFor(argb: Long, options: List<SubtitleColorOption>): String {
        val normalized = (argb and 0x00FFFFFFL) or 0xFF000000L
        return options.firstOrNull { it.argb == normalized }?.label ?: "Custom"
    }
}

/**
 * Curated visual templates. Templates govern look (font, weight, color, opacity, edge,
 * background) without clobbering the user's preferred sizing or screen placement.
 *
 * They follow player convention rather than arbitrary taste: subtitle text is always fully
 * opaque, and presets differ by typeface, weight and edge treatment. Readability comes from
 * the outline, the shadow or the background box, never from dimming the words.
 */
@Immutable
data class SubtitlePreset(
    val id: String,
    val label: String,
    val font: SubtitleFont,
    val weight: SubtitleWeight,
    val textColor: Long,
    val textOpacity: Float,
    val edge: SubtitleEdge,
    val background: SubtitleBackground,
    val backgroundColor: Long,
    val backgroundOpacity: Float,
) {
    fun applyTo(current: SubtitleStyle): SubtitleStyle = current.copy(
        font = font,
        weight = weight,
        textColor = textColor,
        textOpacity = textOpacity,
        edge = edge,
        background = background,
        backgroundColor = backgroundColor,
        backgroundOpacity = backgroundOpacity,
    ).normalized()

    fun matches(style: SubtitleStyle): Boolean {
        val clean = style.normalized()
        if (clean.font != font || clean.weight != weight || clean.textColor != textColor ||
            !approxEqual(clean.textOpacity, snap(textOpacity, 0.05f)) || clean.edge != edge ||
            clean.background != background
        ) {
            return false
        }
        return if (background == SubtitleBackground.NONE) {
            true
        } else {
            clean.backgroundColor == backgroundColor &&
                approxEqual(clean.backgroundOpacity, snap(backgroundOpacity, 0.05f))
        }
    }

    companion object {
        val All = listOf(
            SubtitlePreset(
                id = "default",
                label = "Default",
                font = SubtitleFont.SANS,
                weight = SubtitleWeight.MEDIUM,
                textColor = 0xFFFFFFFFL,
                textOpacity = 1.0f,
                edge = SubtitleEdge.SHADOW,
                background = SubtitleBackground.NONE,
                backgroundColor = 0xFF000000L,
                backgroundOpacity = 0.65f,
            ),
            SubtitlePreset(
                id = "cinema",
                label = "Cinema",
                font = SubtitleFont.SERIF,
                weight = SubtitleWeight.MEDIUM,
                textColor = 0xFFF5EFE0L,
                textOpacity = 1.0f,
                edge = SubtitleEdge.SHADOW,
                background = SubtitleBackground.NONE,
                backgroundColor = 0xFF000000L,
                backgroundOpacity = 0.65f,
            ),
            SubtitlePreset(
                id = "high_contrast",
                label = "High contrast",
                font = SubtitleFont.SANS,
                weight = SubtitleWeight.BOLD,
                textColor = 0xFFFFFFFFL,
                textOpacity = 1.0f,
                edge = SubtitleEdge.OUTLINE,
                background = SubtitleBackground.NONE,
                backgroundColor = 0xFF000000L,
                backgroundOpacity = 0.65f,
            ),
            SubtitlePreset(
                id = "minimal",
                label = "Minimal",
                font = SubtitleFont.SANS,
                weight = SubtitleWeight.REGULAR,
                textColor = 0xFFFFFFFFL,
                textOpacity = 1.0f,
                edge = SubtitleEdge.SHADOW,
                background = SubtitleBackground.NONE,
                backgroundColor = 0xFF000000L,
                backgroundOpacity = 0.65f,
            ),
            SubtitlePreset(
                id = "theater_bar",
                label = "Theater bar",
                font = SubtitleFont.SANS,
                weight = SubtitleWeight.MEDIUM,
                textColor = 0xFFFFFFFFL,
                textOpacity = 1.0f,
                edge = SubtitleEdge.SHADOW,
                background = SubtitleBackground.BAR,
                backgroundColor = 0xFF000000L,
                backgroundOpacity = 0.70f,
            ),
        )
    }
}

@Immutable
@Serializable
data class SubtitleStyle(
    val scale: Float = 1.0f,
    val font: SubtitleFont = SubtitleFont.SANS,
    val weight: SubtitleWeight = SubtitleWeight.MEDIUM,
    val textColor: Long = 0xFFFFFFFFL,
    val textOpacity: Float = 1.0f,
    val edge: SubtitleEdge = SubtitleEdge.SHADOW,
    val background: SubtitleBackground = SubtitleBackground.NONE,
    val backgroundColor: Long = 0xFF000000L,
    val backgroundOpacity: Float = 0.65f,
    val placement: SubtitlePlacement = SubtitlePlacement.BOTTOM,
    val marginFraction: Float = 0.08f,
    val align: SubtitleAlign = SubtitleAlign.CENTER,
    val overrideEmbedded: Boolean = true,
) {
    fun normalized(): SubtitleStyle = copy(
        scale = snap(scale.coerceIn(MIN_SCALE, MAX_SCALE), 0.05f),
        textColor = (textColor and 0x00FFFFFFL) or 0xFF000000L,
        textOpacity = snap(textOpacity.coerceIn(MIN_TEXT_OPACITY, 1.0f), 0.05f),
        backgroundColor = (backgroundColor and 0x00FFFFFFL) or 0xFF000000L,
        backgroundOpacity = snap(backgroundOpacity.coerceIn(MIN_BG_OPACITY, 1.0f), 0.05f),
        marginFraction = snap(marginFraction.coerceIn(0f, MAX_MARGIN_FRACTION), 0.01f),
    )

    fun matchingPreset(): SubtitlePreset? = SubtitlePreset.All.firstOrNull { it.matches(this) }

    fun summary(): String {
        val clean = normalized()
        if (clean == SubtitleStyle()) return "Default"
        val pct = "${(clean.scale * 100).roundToInt()}%"
        val preset = clean.matchingPreset()?.label
        val head = preset ?: clean.font.label
        return "$head · $pct · ${clean.placement.label}"
    }

    companion object {
        const val MIN_SCALE = 0.75f
        const val MAX_SCALE = 2.0f
        const val MIN_TEXT_OPACITY = 0.50f
        const val MIN_BG_OPACITY = 0.20f
        const val MAX_MARGIN_FRACTION = 0.30f
    }
}

object SubtitleStyleCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    fun encode(style: SubtitleStyle): String =
        json.encodeToString(SubtitleStyle.serializer(), style.normalized())

    fun decode(raw: String?): SubtitleStyle {
        if (raw.isNullOrBlank()) return SubtitleStyle()
        return runCatching {
            json.decodeFromString(SubtitleStyle.serializer(), raw).normalized()
        }.getOrDefault(SubtitleStyle())
    }
}

private fun snap(value: Float, step: Float): Float =
    ((value / step).roundToInt() * step).let { (it * 100f).roundToInt() / 100f }

private fun approxEqual(a: Float, b: Float): Boolean = kotlin.math.abs(a - b) < 0.02f
