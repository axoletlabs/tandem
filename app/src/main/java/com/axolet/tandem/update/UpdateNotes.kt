package com.axolet.tandem.update

internal data class UpdateNote(val text: String, val bulleted: Boolean)

internal data class ChangelogRelease(val product: String, val version: String, val notes: List<UpdateNote>)

private val releaseHeading = Regex(
    """^[ \t]*(?:#{1,6}[ \t]+)?(Tandem|Cinepair)[ \t]+v?(\d+(?:\.\d+)*)(?:[ \t]+#+)?[ \t]*$""",
    setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE),
)
private val bulletPrefix = Regex("""^[-*+•][ \t]+""")
private val noteBreak = Regex("""\n{2,}|\n(?=[-*+•][ \t]+)""")

/** Keep document order, including versions used more than once before the Tandem rename. */
internal fun changelogHistory(changelog: String): List<ChangelogRelease> {
    val headings = releaseHeading.findAll(changelog).toList()
    return headings.mapIndexed { index, heading ->
        val end = headings.getOrNull(index + 1)?.range?.first ?: changelog.length
        val (product, version) = heading.destructured
        ChangelogRelease(product, version, parseNotes(changelog.substring(heading.range.last + 1, end)))
    }
}

/** Accept a single release, an older full-history manifest, or legacy notes without a heading. */
internal fun updateNotes(changelog: String, versionName: String): List<UpdateNote> {
    val releases = changelogHistory(changelog)
    if (releases.isEmpty()) return parseNotes(changelog)
    val version = versionName.trim().removePrefix("v").removePrefix("V")
    return releases.firstOrNull { it.version == version }?.notes.orEmpty()
}

private fun parseNotes(text: String): List<UpdateNote> {
    val body = text.lineSequence().map(String::trim)
        .filterNot { it == "…" || it == "..." }
        .joinToString("\n")
        .trim()
    if (body.isEmpty()) return emptyList()

    return body.split(noteBreak).map { block ->
        val prefix = bulletPrefix.find(block)?.value.orEmpty()
        UpdateNote(
            text = block.removePrefix(prefix).replace('\n', ' '),
            bulleted = prefix.isNotEmpty(),
        )
    }
}
