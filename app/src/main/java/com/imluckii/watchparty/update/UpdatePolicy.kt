package com.imluckii.watchparty.update

import java.io.File
import java.security.MessageDigest
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object UpdatePolicy {
    const val MANIFEST_URL = "https://stremio.imlucky.me/apk/latest.json"
    const val MAX_APK_BYTES = 250L * 1024 * 1024

    fun validate(manifest: UpdateManifest): UpdateManifest {
        require(manifest.versionCode > 0) { "Invalid update version." }
        require(manifest.versionName.isNotBlank() && manifest.versionName.length <= 80) { "Invalid update version name." }
        require(manifest.sha256.matches(Regex("(?i)[0-9a-f]{64}"))) { "The update has no valid SHA-256 checksum." }
        val url = manifest.url.toHttpUrlOrNull()
        require(url?.isHttps == true && url.username.isEmpty() && url.password.isEmpty()) { "The update must use a secure HTTPS download." }
        require(manifest.changelog.length <= 32_000) { "Update notes are too large." }
        return manifest.copy(sha256 = manifest.sha256.lowercase())
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
