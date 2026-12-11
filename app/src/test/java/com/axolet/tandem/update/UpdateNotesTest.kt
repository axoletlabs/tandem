package com.axolet.tandem.update

import org.junit.Assert.assertEquals
import org.junit.Test

class UpdateNotesTest {
    @Test
    fun onlyCurrentNotesAreShownWithWrappedBullets() {
        val changelog = """
            Tandem 0.1.19

            - Start a room from Together
              and share its invite.
            - Scan a QR code.
            …

            Tandem 0.1.18

            - Previous release.
        """.trimIndent()

        assertEquals(
            listOf(
                UpdateNote("Start a room from Together and share its invite.", bulleted = true),
                UpdateNote("Scan a QR code.", bulleted = true),
            ),
            updateNotes(changelog, "0.1.19"),
        )
    }

    @Test
    fun plainChangelogsCanContainParagraphsAndBullets() {
        assertEquals(
            listOf(
                UpdateNote("Updates are easier to read.", bulleted = false),
                UpdateNote("Progress stays visible.", bulleted = true),
            ),
            updateNotes("Updates are easier to read.\n\n* Progress stays visible.", "0.1.19"),
        )
    }

    @Test
    fun emptyCurrentSectionDoesNotShowOldNotes() {
        assertEquals(emptyList<UpdateNote>(), updateNotes("Tandem 0.1.19\n…\n\nTandem 0.1.18\n- Old notes.", "0.1.19"))
    }

    @Test
    fun manifestShowsTheNamedReleaseEvenInOlderFullHistory() {
        val changelog = "# Changelog\r\n\r\n## Tandem v0.1.50 ##\r\n- Newer.\r\nTandem 0.1.49\r\n- Matching."

        assertEquals(listOf(UpdateNote("Matching.", true)), updateNotes(changelog, "0.1.49"))
        assertEquals(emptyList<UpdateNote>(), updateNotes(changelog, "0.1.51"))
    }

    @Test
    fun historyPreservesBothProductNamesAndRepeatedVersionsInDocumentOrder() {
        val changelog = """
            # Changelog

            ## Tandem v0.1.9
            - Renamed to Tandem.

            Cinepair 0.1.7
            Room updates.

            • New player.

            Cinepair 0.2.0
            - A different release line.

            Cinepair 0.1.7
            + Earlier room updates.
        """.trimIndent()

        assertEquals(
            listOf(
                ChangelogRelease("Tandem", "0.1.9", listOf(UpdateNote("Renamed to Tandem.", true))),
                ChangelogRelease("Cinepair", "0.1.7", listOf(UpdateNote("Room updates.", false), UpdateNote("New player.", true))),
                ChangelogRelease("Cinepair", "0.2.0", listOf(UpdateNote("A different release line.", true))),
                ChangelogRelease("Cinepair", "0.1.7", listOf(UpdateNote("Earlier room updates.", true))),
            ),
            changelogHistory(changelog),
        )
    }
}
