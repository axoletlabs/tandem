package com.imluckii.cinepair.data

import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * Small on-disk JSON cache. One file per URL, written atomically, with the fetch time stored in
 * the header line so callers can decide whether an entry is fresh or only good enough to fall
 * back to when the network is down.
 */
internal class DiskCache(
    private val root: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    private val writes = java.util.concurrent.atomic.AtomicInteger()

    data class Entry(val body: String, val fetchedAt: Long) {
        fun isFresh(ttlMs: Long, now: Long = System.currentTimeMillis()): Boolean =
            now - fetchedAt in 0..ttlMs
    }

    fun read(key: String): Entry? {
        val file = fileFor(key)
        if (!file.isFile) return null
        return try {
            val text = file.readText()
            val split = text.indexOf('\n')
            if (split <= 0) {
                file.delete()
                return null
            }
            val header = text.substring(0, split)
            if (!header.startsWith(HEADER_PREFIX)) {
                file.delete()
                return null
            }
            val at = header.removePrefix(HEADER_PREFIX).toLongOrNull() ?: run {
                file.delete()
                return null
            }
            Entry(text.substring(split + 1), at)
        } catch (e: IOException) {
            null
        }
    }

    fun write(key: String, body: String) {
        try {
            if (!root.isDirectory && !root.mkdirs()) return
            val target = fileFor(key)
            val temp = File.createTempFile("entry", ".tmp", root)
            try {
                temp.writeText("$HEADER_PREFIX${clock()}\n$body")
                if (!temp.renameTo(target)) {
                    target.delete()
                    if (!temp.renameTo(target)) {
                        temp.copyTo(target, overwrite = true)
                        temp.delete()
                    }
                }
            } finally {
                if (temp.exists()) temp.delete()
            }
            maybePrune()
        } catch (e: IOException) {
            // A cache miss is never fatal; the caller already has a valid response.
        }
    }

    /**
     * Keep the JSON cache bounded. Without this it grew for the life of the install: every
     * catalog page, meta response and search stayed on disk forever.
     *
     * The scan lists and sums the whole directory, so it must not run on every write: a cold
     * home open writes about eight bodies. Once every 32 writes is often enough, and it can
     * overshoot the cap by at most 32 small files.
     */
    private fun maybePrune() {
        if (writes.incrementAndGet() % PRUNE_EVERY != 0) return
        prune()
    }

    private fun prune() {
        val files = root.listFiles()?.filter { it.isFile && it.extension == "cache" } ?: return
        if (files.size <= MAX_FILES && files.sumOf { it.length() } <= MAX_BYTES) return
        val ordered = files.sortedBy { it.lastModified() }
        var count = ordered.size
        var bytes = ordered.sumOf { it.length() }
        for (file in ordered) {
            if (count <= MAX_FILES && bytes <= MAX_BYTES) break
            val length = file.length()
            if (file.delete()) {
                count--
                bytes -= length
            }
        }
    }

    fun delete(key: String) {
        try {
            fileFor(key).delete()
        } catch (e: IOException) {
            // ignore
        }
    }

    fun clear() {
        try {
            root.deleteRecursively()
        } catch (e: IOException) {
            // ignore
        }
    }

    private fun fileFor(key: String): File = File(root, sha256(key) + ".cache")

    private fun sha256(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val HEADER_PREFIX = "v1:"
        const val MAX_FILES = 300
        const val MAX_BYTES = 24L * 1024 * 1024
        const val PRUNE_EVERY = 32
    }
}
