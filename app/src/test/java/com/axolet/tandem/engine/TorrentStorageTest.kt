package com.axolet.tandem.engine

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TorrentStorageTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun maintenanceAndClearProtectLivePlaybackButReclaimOldFiles() {
        val root = temp.newFolder()
        val engine = TorrentStorage(root)
        val settings = TorrentStorage(root)
        val live = engine.openSession()
        try {
            val video = File(engine.newDownload(live), "video.mp4").apply { writeBytes(ByteArray(4096)) }
            val abandoned = File(root, "streams/session-orphan/video.mp4").apply {
                parentFile?.mkdirs()
                writeBytes(ByteArray(4096))
            }
            val oldPieces = File(root, "data/hash/old.mp4").apply {
                parentFile?.mkdirs()
                writeBytes(ByteArray(4096))
            }
            engine.writeMetadata("descriptor", byteArrayOf(1, 2, 3))

            settings.maintain()
            assertFalse(abandoned.exists())
            assertFalse(oldPieces.exists())
            assertTrue(engine.metadataFile("descriptor").isFile)
            assertTrue(settings.usage().active > 0)
            assertTrue(settings.usage().reclaimable > 0)

            assertTrue(settings.clearUnused())
            assertTrue(video.isFile)
            assertEquals(0L, settings.usage().reclaimable)
        } finally {
            engine.closeSession(live)
        }
        assertFalse(live.exists())
        assertEquals(0L, settings.usage().active)
    }

    @Test
    fun metadataCacheEvictsTheOldestDescriptor() {
        val storage = TorrentStorage(temp.newFolder())
        storage.writeMetadata("old", byteArrayOf(1))
        assertTrue(storage.metadataFile("old").setLastModified(1_000))

        repeat(32) { storage.writeMetadata("new-$it", byteArrayOf(1)) }

        assertFalse(storage.metadataFile("old").exists())
        assertTrue((0 until 32).all { storage.metadataFile("new-$it").isFile })
    }
}
