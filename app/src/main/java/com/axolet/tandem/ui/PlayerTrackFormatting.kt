package com.axolet.tandem.ui

import com.axolet.tandem.data.SubtitleOption
import java.util.Locale

/**
 * Names for the language tags that reach the track list. Matroska, HLS and Stremio add-ons are
 * equally inconsistent: "eng", "en-GB", "English" and "Brazilian Portuguese" all turn up, so a
 * tag is read as an ISO code when it looks like one and kept as a name otherwise.
 */
private val Iso639ToIso631 = mapOf(
    "eng" to "en",
    "spa" to "es",
    "fre" to "fr",
    "fra" to "fr",
    "ger" to "de",
    "deu" to "de",
    "ita" to "it",
    "por" to "pt",
    "rus" to "ru",
    "jpn" to "ja",
    "kor" to "ko",
    "chi" to "zh",
    "zho" to "zh",
    "ara" to "ar",
    "hin" to "hi",
    "ben" to "bn",
    "tur" to "tr",
    "pol" to "pl",
    "dut" to "nl",
    "nld" to "nl",
    "swe" to "sv",
    "nor" to "no",
    "dan" to "da",
    "fin" to "fi",
    "cze" to "cs",
    "ces" to "cs",
    "gre" to "el",
    "ell" to "el",
    "heb" to "he",
    "tha" to "th",
    "vie" to "vi",
    "ind" to "id",
    "may" to "ms",
    "msa" to "ms",
    "ukr" to "uk",
    "rum" to "ro",
    "ron" to "ro",
    "bul" to "bg",
    "srp" to "sr",
    "hrv" to "hr",
    "slo" to "sk",
    "slk" to "sk",
    "slv" to "sl",
    "est" to "et",
    "lav" to "lv",
    "lit" to "lt",
    "ice" to "is",
    "isl" to "is",
    "per" to "fa",
    "fas" to "fa",
    "urd" to "ur",
    "tam" to "ta",
    "tel" to "te",
    "mal" to "ml",
    "kan" to "kn",
    "mar" to "mr",
    "guj" to "gu",
    "pan" to "pa",
    "fil" to "tl",
    "tgl" to "tl",
    "alb" to "sq",
    "sqi" to "sq",
    "mac" to "mk",
    "mkd" to "mk",
    "geo" to "ka",
    "kat" to "ka",
    "arm" to "hy",
    "hye" to "hy",
    "aze" to "az",
    "kaz" to "kk",
    "uzb" to "uz",
    "swa" to "sw",
    "afr" to "af",
    "epo" to "eo",
    "cat" to "ca",
    "baq" to "eu",
    "eus" to "eu",
    "glg" to "gl",
    "wel" to "cy",
    "cym" to "cy",
    "gle" to "ga",
    "tib" to "bo",
    "bod" to "bo",
    "bur" to "my",
    "mya" to "my",
)

private val UnknownLanguageTags = setOf("", "und", "unk", "unknown", "none", "null", "n/a", "---")
private val LanguageCodePattern = Regex("^[A-Za-z]{2,3}(?:[-_][A-Za-z0-9]{2,8})*$")
private val TripleSpace = Regex("\\s+")

/** Container labels that carry no information; the language name is the better title. */
private val TrackNameNoise = setOf(
    "", "und", "unk", "unknown", "none", "null", "default", "track", "audio", "subtitle",
    "subtitles", "n/a", "---",
)

/** A container label worth showing as a title, or null when it only repeats "unknown". */
internal fun trackNameOrNull(raw: String?): String? {
    val text = displayText(raw.orEmpty())
    if (text.lowercase(Locale.ROOT) in TrackNameNoise) return null
    return text
}

/** A BCP-47 tag when [raw] is a language code, or null when it is already a display name. */
internal fun languageTagOrNull(raw: String?): String? {
    val tag = raw?.trim().orEmpty()
    if (!LanguageCodePattern.matches(tag)) return null
    val withHyphen = tag.replace('_', '-')
    val primary = withHyphen.substringBefore('-').lowercase(Locale.ROOT)
    val mapped = if (primary.length == 3) Iso639ToIso631[primary] ?: return null else primary
    val rest = withHyphen.substring(primary.length)
        .split('-')
        .filter { it.isNotEmpty() }
        .joinToString("-") { part -> if (part.length in 2..3) part.uppercase(Locale.ROOT) else part }
    return if (rest.isEmpty()) mapped else "$mapped-$rest"
}

/** The language name for a tag, or null when the file does not say. */
internal fun languageName(tag: String?): String? {
    val raw = tag?.trim().orEmpty()
    if (raw.lowercase(Locale.ROOT) in UnknownLanguageTags) return null
    Iso639ToIso631[raw.lowercase(Locale.ROOT)]?.let { return localeName(it) ?: raw }
    // A full name such as "English" or "Brazilian Portuguese": keep it, tidied.
    if (!LanguageCodePattern.matches(raw)) return displayText(raw)
    val tagWithHyphen = raw.replace('_', '-')
    val primary = tagWithHyphen.substringBefore('-').lowercase(Locale.ROOT)
    if (primary.length == 3) {
        // An unmapped three-letter code: Locale cannot name it, so show what the file said.
        val mapped = Iso639ToIso631[primary] ?: return displayText(tagWithHyphen)
        return localeName(mapped + tagWithHyphen.substring(primary.length)) ?: displayText(tagWithHyphen)
    }
    return localeName(tagWithHyphen) ?: displayText(tagWithHyphen)
}

private fun localeName(tag: String): String? {
    val locale = Locale.forLanguageTag(tag)
    if (locale.language.isEmpty()) return null
    val name = if (locale.country.isNotEmpty() || locale.script.isNotEmpty()) {
        locale.getDisplayName(Locale.getDefault())
    } else {
        locale.getDisplayLanguage(Locale.getDefault())
    }
    return name?.takeIf { it.isNotBlank() && !it.equals(locale.language, true) && it.lowercase(Locale.ROOT) != "und" }
}

/** Sentence-case a label without flattening deliberate casing such as "SDH". */
internal fun displayText(raw: String): String {
    val text = raw.trim().replace(TripleSpace, " ")
    if (text.isEmpty()) return text
    val allLower = text == text.lowercase(Locale.getDefault())
    if (allLower) {
        return text.split(' ').joinToString(" ") { word ->
            word.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
        }
    }
    return text.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
}

/** A short codec name for the audio row, e.g. "E-AC-3" instead of "audio/eac3". */
internal fun audioCodecName(mimeType: String?): String? {
    val mime = mimeType?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return null
    return when (mime) {
        "audio/mp4a-latm", "audio/aac", "audio/aac-latm", "audio/x-aac" -> "AAC"
        "audio/ac3", "audio/x-ac3" -> "AC-3"
        "audio/eac3", "audio/x-eac3" -> "E-AC-3"
        "audio/eac3-joc" -> "E-AC-3 JOC"
        "audio/vnd.dts" -> "DTS"
        "audio/vnd.dts.hd" -> "DTS-HD"
        "audio/vnd.dts.uhd", "audio/dts.uhd" -> "DTS:X"
        "audio/true-hd", "audio/vnd.dolby.mlp" -> "TrueHD"
        "audio/vnd.dolby.dd+" -> "Dolby Digital Plus"
        "audio/opus" -> "Opus"
        "audio/vorbis" -> "Vorbis"
        "audio/flac", "audio/x-flac" -> "FLAC"
        "audio/mpeg", "audio/mp3" -> "MP3"
        "audio/x-ms-wma", "audio/wma" -> "WMA"
        "audio/amr", "audio/amr-wb" -> "AMR"
        "audio/x-ape" -> "APE"
        "audio/x-alac" -> "ALAC"
        else -> mime.substringAfter('/', mime).uppercase(Locale.ROOT).takeIf { it.isNotEmpty() && it != mime }
    }
}

/** "Stereo", "5.1", or null when the container never said. */
internal fun audioChannelName(count: Int): String? = when {
    count <= 0 -> null
    count == 1 -> "Mono"
    count == 2 -> "Stereo"
    count == 3 -> "2.1"
    count == 6 -> "5.1"
    count == 7 -> "6.1"
    count == 8 -> "7.1"
    else -> "$count channels"
}

/** Small tags for a subtitle row: forced tracks and hearing-impaired captions are worth knowing. */
internal fun subtitleBadges(label: String?, forced: Boolean, caption: Boolean): List<String> {
    val text = label.orEmpty().lowercase(Locale.ROOT)
    val badges = ArrayList<String>(2)
    if (forced) badges += "Forced"
    val hearingImpaired = text.contains("sdh") ||
        text.contains("hearing impaired") ||
        text.contains("hard of hearing") ||
        Regex("(^|[^a-z])cc([^a-z]|$)").containsMatchIn(text)
    if (caption || hearingImpaired) badges += "SDH"
    if (text.contains("commentary")) badges += "Commentary"
    return badges
}

/** Small tags for an audio row, so an audio-description or commentary track is never a surprise. */
internal fun audioBadges(
    label: String?,
    description: Boolean,
    dub: Boolean,
    commentary: Boolean,
): List<String> {
    val text = label.orEmpty().lowercase(Locale.ROOT)
    val badges = ArrayList<String>(2)
    val described = description || text.contains("audio description") || text.contains("descriptive")
    if (described) badges += "Description" else if (dub) badges += "Dub"
    if (commentary || text.contains("commentary")) badges += "Commentary"
    return badges
}

/** "English · AC-3 · 5.1" without empty or repeated parts. */
internal fun trackDetail(vararg parts: String?): String? = parts
    .filterNotNull()
    .map { it.trim() }
    .filter { it.isNotEmpty() }
    .joinToString(" · ")
    .ifEmpty { null }

/**
 * Add-on subtitle options, deduplicated by file and ordered by language. Two add-ons often return
 * the same file for the same release, and the merged list used to repeat it once per add-on.
 */
internal fun orderSubtitleOptions(options: List<SubtitleOption>): List<SubtitleOption> {
    val seen = HashSet<String>(options.size)
    val unique = ArrayList<SubtitleOption>(options.size)
    for (option in options) {
        val url = option.url.trim()
        if (url.isEmpty()) continue
        if (!seen.add(url.substringBefore('#').lowercase(Locale.ROOT))) continue
        unique += if (url == option.url) option else option.copy(url = url)
    }
    return unique.sortedWith(
        compareBy(
            { languageName(it.lang)?.lowercase(Locale.getDefault()) ?: "\uFFFF" },
            { it.lang.lowercase(Locale.getDefault()) },
            { it.addon.lowercase(Locale.getDefault()) },
        ),
    )
}
