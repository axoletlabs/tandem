package com.axolet.tandem.update

internal data class UpdateNote(val text: String, val bulleted: Boolean)

private val releaseHeading = Regex("""^Tandem\s+v?\d+(?:\.\d+)*$""", RegexOption.IGNORE_CASE)
private val bulletPrefix = Regex("""^[-*+•][ \t]+""")
private val noteBreak = Regex("""\n{2,}|\n(?=[-*+•][ \t]+)""")

/** The manifest carries the full changelog. Show only the current release. */
internal fun updateNotes(changelog: String): List<UpdateNote> {
    val lines = changelog.lineSequence().map(String::trim).dropWhile(String::isBlank).toList()
    val withoutHeading = if (lines.firstOrNull()?.matches(releaseHeading) == true) lines.drop(1) else lines
    val current = withoutHeading
        .takeWhile { !it.matches(releaseHeading) }
        .filterNot { it == "…" || it == "..." }
        .joinToString("\n")
        .trim()
    if (current.isEmpty()) return emptyList()

    return current.split(noteBreak).map { block ->
        val prefix = bulletPrefix.find(block)?.value.orEmpty()
        UpdateNote(
            text = block.removePrefix(prefix).replace('\n', ' '),
            bulleted = prefix.isNotEmpty(),
        )
    }
}
