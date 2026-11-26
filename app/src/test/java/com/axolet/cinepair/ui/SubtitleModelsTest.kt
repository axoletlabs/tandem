package com.axolet.cinepair.ui

import org.junit.Assert.*
import org.junit.Test

class SubtitleModelsTest {

    @Test
    fun defaultsMatchDefaultPreset() {
        val style = SubtitleStyle()
        assertEquals("Default", style.summary())
        assertEquals("default", style.matchingPreset()?.id)
        assertEquals(style, style.normalized())
    }

    @Test
    fun normalizedClampsOutOfRangeValuesAndSnapsSteps() {
        val extreme = SubtitleStyle(
            scale = 5.0f,
            textColor = 0x00FFD60AL,
            textOpacity = 0.1f,
            backgroundColor = 0x120B1D36L,
            backgroundOpacity = 2.0f,
            marginFraction = -0.5f,
        ).normalized()

        assertEquals(SubtitleStyle.MAX_SCALE, extreme.scale, 0.001f)
        assertEquals(0xFFFFD60AL, extreme.textColor)
        assertEquals(SubtitleStyle.MIN_TEXT_OPACITY, extreme.textOpacity, 0.001f)
        assertEquals(0xFF0B1D36L, extreme.backgroundColor)
        assertEquals(1.0f, extreme.backgroundOpacity, 0.001f)
        assertEquals(0f, extreme.marginFraction, 0.001f)

        val lowScale = SubtitleStyle(scale = 0.2f, marginFraction = 0.9f, backgroundOpacity = 0.05f).normalized()
        assertEquals(SubtitleStyle.MIN_SCALE, lowScale.scale, 0.001f)
        assertEquals(SubtitleStyle.MAX_MARGIN_FRACTION, lowScale.marginFraction, 0.001f)
        assertEquals(SubtitleStyle.MIN_BG_OPACITY, lowScale.backgroundOpacity, 0.001f)
    }

    @Test
    fun presetsUpdateLookWithoutOverwritingSizingOrPlacement() {
        val customizedPlacement = SubtitleStyle(
            scale = 1.45f,
            placement = SubtitlePlacement.TOP,
            marginFraction = 0.16f,
            align = SubtitleAlign.LEFT,
            overrideEmbedded = false,
        )
        val boxed = SubtitlePreset.All.first { it.id == "boxed" }
        val applied = boxed.applyTo(customizedPlacement)

        assertEquals(1.45f, applied.scale, 0.001f)
        assertEquals(SubtitlePlacement.TOP, applied.placement)
        assertEquals(0.16f, applied.marginFraction, 0.001f)
        assertEquals(SubtitleAlign.LEFT, applied.align)
        assertFalse(applied.overrideEmbedded)
        assertEquals(SubtitleBackground.ROUNDED, applied.background)
        assertEquals(SubtitleWeight.BOLD, applied.weight)
        assertEquals(SubtitleEdge.NONE, applied.edge)
        assertEquals("boxed", applied.matchingPreset()?.id)
        assertEquals("Boxed · 145% · Top", applied.summary())
    }

    @Test
    fun codecRoundTripsAndFallsBackSafelyOnBadJson() {
        val original = SubtitleStyle(
            scale = 1.35f,
            font = SubtitleFont.SERIF,
            weight = SubtitleWeight.BOLD,
            textColor = 0xFF64D2FFL,
            textOpacity = 0.85f,
            edge = SubtitleEdge.SHADOW,
            background = SubtitleBackground.BAR,
            backgroundColor = 0xFF0B1D36L,
            backgroundOpacity = 0.80f,
            placement = SubtitlePlacement.MIDDLE,
            marginFraction = 0.12f,
            align = SubtitleAlign.RIGHT,
            overrideEmbedded = false,
        )
        val encoded = SubtitleStyleCodec.encode(original)
        val decoded = SubtitleStyleCodec.decode(encoded)
        assertEquals(original, decoded)

        assertEquals(SubtitleStyle(), SubtitleStyleCodec.decode(null))
        assertEquals(SubtitleStyle(), SubtitleStyleCodec.decode(""))
        assertEquals(SubtitleStyle(), SubtitleStyleCodec.decode("{not-json"))

        val partial = SubtitleStyleCodec.decode("""{"scale": 9.9, "font": "MONO", "futureField": 123}""")
        assertEquals(SubtitleStyle.MAX_SCALE, partial.scale, 0.001f)
        assertEquals(SubtitleFont.MONO, partial.font)
        assertEquals(SubtitlePlacement.BOTTOM, partial.placement)
    }

    @Test
    fun trimBlankLineBoundsStripsLeadingAndTrailingNewlines() {
        assertEquals(0 until 0, trimBlankLineBounds(""))
        assertEquals(0 until 0, trimBlankLineBounds("\r\n\n"))
        assertEquals(2 until 7, trimBlankLineBounds("\n\rHello\r\n"))
        assertEquals(0 until 12, trimBlankLineBounds("Line 1\nLine2"))
    }
}
