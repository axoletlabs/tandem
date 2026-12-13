package com.axolet.tandem.ui

import com.axolet.tandem.update.UpdatePhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class UpdateSheetTest {
    @Test fun softwareUpdatesAreNotSettingsDestinations() {
        assertFalse(SettingsPage.entries.any { it.title == "Software update" || it.title == "Release notes" })
    }

    @Test fun theArchiveKeepsTheInstalledReleaseWhenANewerVersionIsOffered() {
        val history = listOf("0.1.50", "0.1.49").map { ChangelogEntry(it, "Version $it", emptyList(), null) }
        assertEquals(history.drop(1), earlierReleases(history, null))
        assertEquals(history.drop(1), earlierReleases(history, "0.1.50"))
        assertEquals(history, earlierReleases(history, "0.1.51"))
    }

    @Test fun installedAndAvailableBuildsHaveDistinctStatuses() {
        assertEquals("Up to date", UpdatePhase.UP_TO_DATE.statusLabel())
        assertEquals("Update available", UpdatePhase.AVAILABLE.statusLabel())
        assertEquals("Ready to install", UpdatePhase.READY.statusLabel())
    }
}
