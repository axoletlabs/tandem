package com.axolet.tandem.ui

import com.axolet.tandem.data.SubtitleOption
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PlayerTrackFormattingTest {

    private lateinit var previousLocale: Locale

    @Before
    fun useEnglishLanguageNames() {
        previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.ENGLISH)
    }

    @After
    fun restoreLocale() {
        Locale.setDefault(previousLocale)
    }

    @Test
    fun languageNamesCoverCodesAndPlainNames() {
        assertEquals("English", languageName("eng"))
        assertEquals("English", languageName("en"))
        assertEquals("English", languageName("English"))
        assertEquals("Spanish", languageName("spa"))
        assertEquals("Portuguese (Brazil)", languageName("pt-BR"))
        assertNull(languageName("und"))
        assertNull(languageName(null))
        assertNull(languageName("  "))
    }

    @Test
    fun onlyRealCodesBecomeLanguageTags() {
        assertEquals("en", languageTagOrNull("eng"))
        assertEquals("pt-BR", languageTagOrNull("pt_br"))
        assertEquals("en", languageTagOrNull("en"))
        assertNull(languageTagOrNull("English"))
        assertNull(languageTagOrNull(null))
    }

    @Test
    fun codecNamesAreTheOnesPeopleRecognise() {
        assertEquals("AAC", audioCodecName("audio/mp4a-latm"))
        assertEquals("AC-3", audioCodecName("audio/ac3"))
        assertEquals("E-AC-3", audioCodecName("audio/eac3"))
        assertEquals("DTS-HD", audioCodecName("audio/vnd.dts.hd"))
        assertEquals("Opus", audioCodecName("audio/opus"))
        assertNull(audioCodecName(null))
        assertNull(audioCodecName("  "))
    }

    @Test
    fun channelCountsUseNamesPeopleKnow() {
        assertEquals("Mono", audioChannelName(1))
        assertEquals("Stereo", audioChannelName(2))
        assertEquals("5.1", audioChannelName(6))
        assertEquals("7.1", audioChannelName(8))
        assertEquals("4 channels", audioChannelName(4))
        assertNull(audioChannelName(0))
        assertNull(audioChannelName(-1))
    }

    @Test
    fun badgesCallOutForcedHearingImpairedAndDescribedTracks() {
        assertEquals(listOf("Forced"), subtitleBadges("English", forced = true, caption = false))
        assertTrue(subtitleBadges("English SDH", forced = false, caption = false).contains("SDH"))
        assertTrue(subtitleBadges("English (CC)", forced = false, caption = false).contains("SDH"))
        assertTrue(subtitleBadges(null, forced = false, caption = true).contains("SDH"))
        assertEquals(emptyList<String>(), subtitleBadges("English", forced = false, caption = false))

        assertTrue(
            audioBadges("English", description = true, dub = false, commentary = false)
                .contains("Description"),
        )
        assertTrue(
            audioBadges("Director commentary", description = false, dub = false, commentary = true)
                .contains("Commentary"),
        )
        assertEquals(emptyList<String>(), audioBadges("English", description = false, dub = false, commentary = false))
    }

    @Test
    fun containerNoiseIsNotShownAsATitle() {
        assertNull(trackNameOrNull(null))
        assertNull(trackNameOrNull("und"))
        assertNull(trackNameOrNull("  "))
        assertNull(trackNameOrNull("Unknown"))
        assertEquals("Director commentary", trackNameOrNull("Director commentary"))
    }

    @Test
    fun addonSubtitleOptionsAreDedupedAndSorted() {
        val options = listOf(
            SubtitleOption(id = "b", url = "https://subs.example/b.srt", lang = "Spanish", addon = "Beta"),
            SubtitleOption(id = "a", url = "https://subs.example/a.srt", lang = "English", addon = "Alpha"),
            SubtitleOption(id = "dup", url = "https://subs.example/a.srt", lang = "English", addon = "Beta"),
            SubtitleOption(id = "blank", url = "   ", lang = "French", addon = "Beta"),
            SubtitleOption(id = "z", url = "https://subs.example/z.srt", lang = "und", addon = "Zed"),
        )

        val ordered = orderSubtitleOptions(options)

        // One row per file, languages alphabetical, an unnamed language last.
        assertEquals(listOf("a", "b", "z"), ordered.map { it.id })
    }

    @Test
    fun detailLinesDropRepeatedOrEmptyParts() {
        assertEquals("English · 5.1", trackDetail("English", null, "", "5.1"))
        assertNull(trackDetail(null, "", "  "))
    }
}
