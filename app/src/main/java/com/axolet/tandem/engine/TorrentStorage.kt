package com.axolet.tandem.engine

import android.system.Os
import java.io.File
import java.nio.file.Files

/** Keeps video files private to a live engine session. Only torrent descriptors are reusable. */
internal class TorrentStorage(private val root: File) {
    private val streams = File(root, "streams")
    private val metadata = File(root, "meta")

    data class Usage(val active: Long, val reclaimable: Long)

    fun openSession(): File = synchronized(lock) {
        streams.mkdirs()
        Files.createTempDirectory(streams.toPath(), "session-").toFile().also { activeSessions += it }
    }

    fun closeSession(directory: File): Unit = synchronized(lock) {
        if (activeSessions.remove(directory)) directory.deleteRecursively()
    }

    fun newDownload(session: File): File =
        Files.createTempDirectory(session.toPath(), "torrent-").toFile()

    fun hasSpace(): Boolean = root.parentFile?.usableSpace?.let { it >= MIN_FREE_BYTES } == true

    fun metadataFile(hash: String): File = File(metadata, "$hash.torrent")

    fun writeMetadata(hash: String, bytes: ByteArray): Unit = synchronized(lock) {
        if (bytes.isEmpty() || bytes.size > METADATA_LIMIT_BYTES) return@synchronized
        metadata.mkdirs()
        val target = metadataFile(hash)
        val temporary = File.createTempFile("entry-", ".tmp", metadata)
        try {
            temporary.writeBytes(bytes)
            if (temporary.renameTo(target)) trimMetadata()
        } finally {
            temporary.delete()
        }
    }

    fun maintain() = synchronized(lock) {
        clearUnusedStreams()
        metadata.listFiles()?.filter { it.extension == "tmp" }?.forEach { it.delete() }
        trimMetadata()
    }

    fun clearUnused(): Boolean = synchronized(lock) {
        val streamsCleared = clearUnusedStreams()
        val metadataCleared = metadata.deleteRecursively()
        streamsCleared && metadataCleared
    }

    fun usage(): Usage = synchronized(lock) {
        val sessions = streams.listFiles().orEmpty().partition { it in activeSessions }
        val otherFiles = root.listFiles()?.filter { it != streams }.orEmpty()
        Usage(
            active = sessions.first.sumOf(::allocatedSize),
            reclaimable = (sessions.second + otherFiles).sumOf(::allocatedSize),
        )
    }

    private fun clearUnusedStreams(): Boolean {
        val abandoned = streams.listFiles()?.filterNot { it in activeSessions }.orEmpty()
        val legacy = root.listFiles()?.filter { it != streams && it != metadata }.orEmpty()
        var cleared = true
        for (directory in abandoned + legacy) {
            if (!directory.deleteRecursively()) cleared = false
        }
        return cleared
    }

    private fun trimMetadata() {
        val entries = metadata.listFiles()?.filter { it.extension == "torrent" }.orEmpty()
        var bytes = entries.sumOf { it.length() }
        var remaining = entries.size
        for (file in entries.sortedBy { it.lastModified() }) {
            if (bytes <= METADATA_LIMIT_BYTES && remaining <= MAX_DESCRIPTORS) break
            val size = file.length()
            if (file.delete()) {
                bytes -= size
                remaining--
            }
        }
    }

    private fun allocatedSize(directory: File): Long =
        directory.walkTopDown().filter { it.isFile }.sumOf { file ->
            // Sparse torrent files can report the full movie length while occupying a few MB.
            runCatching { Os.stat(file.absolutePath).st_blocks * 512L }.getOrElse { file.length() }
        }

    private companion object {
        const val METADATA_LIMIT_BYTES = 12L * 1024 * 1024
        const val MAX_DESCRIPTORS = 32
        const val MIN_FREE_BYTES = 512L * 1024 * 1024
        val lock = Any()
        val activeSessions = HashSet<File>()
    }
}
