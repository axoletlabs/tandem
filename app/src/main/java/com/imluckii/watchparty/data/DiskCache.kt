package com.imluckii.watchparty.data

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
        } catch (e: IOException) {
            // A cache miss is never fatal; the caller already has a valid response.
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
    }
}
