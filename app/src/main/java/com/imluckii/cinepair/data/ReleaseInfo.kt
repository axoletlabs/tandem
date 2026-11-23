package com.imluckii.cinepair.data

/**
 * Turns a Torrentio-style release string into the handful of attributes a person actually
 * decides on: title, year, quality, HDR, audio, size and seeders. The raw name stays available
 * for the details line, but the row never leads with it.
 */
data class ReleaseInfo(
    val title: String,
    val year: String? = null,
    /** `4K`, `1080p`, `720p`, `480p`, or null when the name carries no resolution. */
    val quality: String? = null,
    /** `DV`, `HDR10+`, `HDR`, or a combination such as `DV · HDR`. */
    val vision: String? = null,
    val audio: String? = null,
    val codec: String? = null,
    /** `BluRay`, `WEB-DL`, `HDTV`, … */
    val source: String? = null,
    val size: String? = null,
    val seeders: Int? = null,
    val languages: List<String> = emptyList(),
    /** What Torrentio calls the provider, e.g. `EXT`, `1337x`, `Torrentio`. */
    val provider: String? = null,
    /** Everything after the title/year in the release name, for a quiet second line. */
    val detail: String = "",
) {
    /** True when the release advertises a high dynamic range master. */
    val isHdr: Boolean get() = vision != null
}

object ReleaseInfoParser {

    private val YEAR = Regex("""\b(19[5-9]\d|20[0-4]\d)\b""")
    private val SIZE = Regex("""\b(\d+(?:\.\d+)?\s?(?:GB|GiB|MB|MiB))\b""", RegexOption.IGNORE_CASE)
    private val SEEDERS = Regex("""(?:👤|👥|⬆|⇧|Seeds?)\s*[:·]?\s*(\d+)""", RegexOption.IGNORE_CASE)
    private val BARE_LEADING_COUNT = Regex("""^\s*(\d{1,6})\s+(?=[\d.]+\s?(?:GB|MB))""", RegexOption.IGNORE_CASE)
    private val LANGUAGE_TAG = Regex("""\b(HINDI|HIN|TAMIL|TAM|TELUGU|TEL|MALAYALAM|MAL|KANNADA|KAN|BENGALI|BEN|PUNJABI|PAN|MARATHI|GUJARATI|ENG|ENGLISH|FRENCH|FRE|SPANISH|SPA|GERMAN|GER|ITALIAN|ITA|PORTUGUESE|POR|RUSSIAN|RUS|JAPANESE|JPN|KOREAN|KOR|CHINESE|CHI|ARABIC|ARA)\b""", RegexOption.IGNORE_CASE)

    // Order matters: the longest spelling wins so "HDR10+" never reads as "HDR".
    private val VISION = listOf(
        "DV HDR10+" to Regex("""\b(?:DV|DoVi|Dolby[ .]?Vision)\b.*\bHDR10\+|\bHDR10\+.*\b(?:DV|DoVi|Dolby[ .]?Vision)\b""", RegexOption.IGNORE_CASE),
        "DV · HDR" to Regex("""\b(?:DV|DoVi|Dolby[ .]?Vision)\b.*\bHDR(?:10)?\b""", RegexOption.IGNORE_CASE),
        "HDR10+" to Regex("""\bHDR10\+""", RegexOption.IGNORE_CASE),
        "DV" to Regex("""\b(?:DV|DoVi|Dolby[ .]?Vision)\b""", RegexOption.IGNORE_CASE),
        "HDR" to Regex("""\bHDR(?:10)?\b""", RegexOption.IGNORE_CASE),
    )

    private val AUDIO = listOf(
        "DTS-HD 7.1" to Regex("""\bDTS[- .]?HD(?:[ .]?MA)?[ .]?7[ .]1\b""", RegexOption.IGNORE_CASE),
        "DTS-HD 5.1" to Regex("""\bDTS[- .]?HD(?:[ .]?MA)?[ .]?5[ .]1\b""", RegexOption.IGNORE_CASE),
        "DTS-HD" to Regex("""\bDTS[- .]?HD(?:[ .]?MA)?\b""", RegexOption.IGNORE_CASE),
        "TrueHD" to Regex("""\bTrueHD\b""", RegexOption.IGNORE_CASE),
        "Atmos" to Regex("""\bAtmos\b""", RegexOption.IGNORE_CASE),
        "DD+ 7.1" to Regex("""\bDDP[ .]?7[ .]1|\bDD\+[ .]?7[ .]1""", RegexOption.IGNORE_CASE),
        "DD+ 5.1" to Regex("""\bDDP[ .]?5[ .]1|\bDD\+[ .]?5[ .]1""", RegexOption.IGNORE_CASE),
        "DD 5.1" to Regex("""\bDD[ .]?5[ .]1|\bAC-?3\b""", RegexOption.IGNORE_CASE),
        "AAC 5.1" to Regex("""\bAAC[ .]?5[ .]1""", RegexOption.IGNORE_CASE),
        "AAC" to Regex("""\bAAC\b""", RegexOption.IGNORE_CASE),
    )

    private val SOURCE = listOf(
        "BluRay" to Regex("""\bUHD[ .]?Blu-?ray\b|\bBlu-?ray\b|\bBDRip\b|\bBRRip\b""", RegexOption.IGNORE_CASE),
        "WEB" to Regex("""\bWEB-?DL\b|\bWEBRip\b|\bWEB\b""", RegexOption.IGNORE_CASE),
        "HDTV" to Regex("""\bHDTV\b|\bHDTS\b|\bDVDRip\b""", RegexOption.IGNORE_CASE),
    )

    private val CODEC = listOf(
        "HEVC" to Regex("""\b[xh][ .]?265\b|\bHEVC\b""", RegexOption.IGNORE_CASE),
        "H.264" to Regex("""\b[xh][ .]?264\b|\bAVC\b""", RegexOption.IGNORE_CASE),
        "AV1" to Regex("""\bAV1\b""", RegexOption.IGNORE_CASE),
    )

    private val QUALITY = listOf(
        "4K" to Regex("""\b2160p\b|\b4K\b|\bUHD\b""", RegexOption.IGNORE_CASE),
        "1080p" to Regex("""\b1080p\b""", RegexOption.IGNORE_CASE),
        "720p" to Regex("""\b720p\b""", RegexOption.IGNORE_CASE),
        "480p" to Regex("""\b480p\b""", RegexOption.IGNORE_CASE),
        "CAM" to Regex("""\bCAM\b|\bHDCAM\b|\bTS\b""", RegexOption.IGNORE_CASE),
    )

    /**
     * @param streamName Torrentio's own `name` field, usually "Torrentio\n4k HDR"; only the
     *   provider line is used.
     * @param title Torrentio's `title`, the release name plus a meta line.
     * @param description fallback when `title` is empty.
     */
    fun parse(streamName: String, title: String, description: String? = null): ReleaseInfo {
        val nameLines = streamName.split('\n').map(String::trim).filter(String::isNotEmpty)
        val provider = nameLines.firstOrNull()?.takeIf { it.isNotBlank() }

        val titleLines = title.split('\n').map(String::trim).filter(String::isNotEmpty)
        val release = titleLines.firstOrNull().orEmpty()
        val meta = (titleLines.drop(1) + description.orEmpty())
            .joinToString(" · ")
            .stripGlyphs()

        val haystack = "$release · $meta"
        val seeders = SEEDERS.findFirstInt(haystack)
            ?: BARE_LEADING_COUNT.find(meta)?.groupValues?.get(1)?.toIntOrNull()
            ?: BARE_LEADING_COUNT.find(haystack)?.groupValues?.get(1)?.toIntOrNull()

        val size = SIZE.find(haystack)?.groupValues?.get(1)?.replace(Regex("\\s+"), " ")?.uppercase()
            ?.replace("GIB", "GB")?.replace("MIB", "MB")

        val parsedTitle = cleanTitle(release)

        return ReleaseInfo(
            title = parsedTitle,
            year = YEAR.find(release)?.value,
            quality = QUALITY.firstMatch(release) ?: QUALITY.firstMatch(streamName),
            vision = VISION.firstMatch(release),
            audio = AUDIO.firstMatch(release),
            codec = CODEC.firstMatch(release),
            source = SOURCE.firstMatch(release),
            size = size,
            seeders = seeders,
            languages = languagesOf(release),
            provider = provider,
            detail = detailOf(release, parsedTitle),
        )
    }

    /** Everything else in the release name, minus the title and what the row shows as chips. */
    private fun detailOf(release: String, title: String): String {
        var text = release
        if (title.isNotBlank()) {
            val at = text.indexOf(title, ignoreCase = true)
            if (at >= 0) text = text.substring(at + title.length)
        }
        listOf(YEAR, SIZE).forEach { regex -> text = text.replace(regex, " ") }
        listOf(VISION, AUDIO, SOURCE, CODEC, QUALITY).forEach { group ->
            group.forEach { (_, regex) -> text = text.replace(regex, " ") }
        }
        return text
            .replace('[', ' ').replace(']', ' ')
            .replace('(', ' ').replace(')', ' ')
            .replace('.', ' ').replace('_', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('-', '–', '·')
            .trim()
    }

    private fun cleanTitle(release: String): String {
        // Keep the words before the first hard attribute token; release names are space or dot
        // separated, so a dot becomes a space and the title reads naturally.
        val stop = listOf(YEAR, QUALITY.first().second, QUALITY[1].second, VISION.first().second)
            .mapNotNull { it.find(release)?.range?.first }
            .filter { it > 0 }
            .minOrNull() ?: release.length
        return release.take(stop)
            .replace('.', ' ')
            .replace('_', ' ')
            .replace(Regex("\\s*\\(\\s*$"), "")
            .replace(Regex("[\\[\\](){}]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('-', '–', '·')
            .ifBlank { release.trim() }
    }

    private fun languagesOf(release: String): List<String> {
        val found = LANGUAGE_TAG.findAll(release).map { it.value.uppercase() }.toMutableList()
        if (Regex("""\bMULTI\b|\bDUAL\b""", RegexOption.IGNORE_CASE).containsMatchIn(release)) found.add(0, "Multi")
        val canonical = found.map {
            when (it) {
                "ENGLISH" -> "EN"
                "HINDI" -> "HI"
                "FRENCH" -> "FR"
                "SPANISH" -> "ES"
                "GERMAN" -> "DE"
                "ITALIAN" -> "IT"
                "PORTUGUESE" -> "PT"
                "RUSSIAN" -> "RU"
                "JAPANESE" -> "JA"
                "KOREAN" -> "KO"
                "CHINESE" -> "ZH"
                "ARABIC" -> "AR"
                else -> it
            }
        }
        return canonical.distinct().take(3)
    }

    private fun List<Pair<String, Regex>>.firstMatch(text: String): String? =
        firstOrNull { (_, regex) -> regex.containsMatchIn(text) }?.first

    private fun Regex.findFirstInt(text: String): Int? =
        find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()

    /** Torrentio decorates meta with colour emoji that fight the monochrome type. */
    fun String.stripGlyphs(): String {
        val marks = Regex("[\\u2600-\\u27BF\\uFE0F\\uD83C-\\uDBFF\\uDC00-\\uDFFF]")
        return replace(marks, " ")
            .replace(Regex("\\s+"), " ")
            .replace(Regex("\\s*[|]\\s*"), " · ")
            .replace(Regex("(?:\\s*·\\s*)+"), " · ")
            .trim()
            .trim('·')
            .trim()
    }
}
