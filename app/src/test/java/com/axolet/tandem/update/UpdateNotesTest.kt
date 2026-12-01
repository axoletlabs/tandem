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
            updateNotes(changelog),
        )
    }

    @Test
    fun plainChangelogsCanContainParagraphsAndBullets() {
        assertEquals(
            listOf(
                UpdateNote("Updates are easier to read.", bulleted = false),
                UpdateNote("Progress stays visible.", bulleted = true),
            ),
            updateNotes("Updates are easier to read.\n\n* Progress stays visible."),
        )
    }

    @Test
    fun emptyCurrentSectionDoesNotShowOldNotes() {
        assertEquals(emptyList<UpdateNote>(), updateNotes("Tandem 0.1.19\n…\n\nTandem 0.1.18\n- Old notes."))
    }
}
