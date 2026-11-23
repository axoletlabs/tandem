package com.imluckii.cinepair.update

import java.io.File
import java.security.MessageDigest
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object UpdatePolicy {
    /** New host first; the previous host still serves the same manifest during the move. */
    val MANIFEST_URLS = listOf(
        "https://cinepair.axolet.com/apk/latest.json",
        "https://stremio.imlucky.me/apk/latest.json",
    )
    const val MANIFEST_URL = "https://cinepair.axolet.com/apk/latest.json"
    const val MAX_APK_BYTES = 250L * 1024 * 1024

    fun validate(manifest: UpdateManifest): UpdateManifest {
        require(manifest.versionCode > 0) { "Invalid update version." }
        require(manifest.versionName.isNotBlank() && manifest.versionName.length <= 80) { "Invalid update version name." }
        require(manifest.sha256.matches(Regex("(?i)[0-9a-f]{64}"))) { "The update has no valid SHA-256 checksum." }
        val url = manifest.url.toHttpUrlOrNull()
        require(url?.isHttps == true && url.username.isEmpty() && url.password.isEmpty()) { "The update must use a secure HTTPS download." }
        manifest.urlArmv7?.let { raw ->
            val alt = raw.toHttpUrlOrNull()
            require(alt?.isHttps == true && alt.username.isEmpty() && alt.password.isEmpty()) { "The 32-bit update must use a secure HTTPS download." }
            require(!manifest.sha256Armv7.isNullOrBlank()) { "The 32-bit update has no checksum." }
        }
        require(manifest.changelog.length <= 32_000) { "Update notes are too large." }
        return manifest.copy(sha256 = manifest.sha256.lowercase())
    }

    /**
     * The download for this phone. A device that only advertises 32-bit ARM must not be handed
     * the arm64 split; if the release has no split for it, the primary APK is still tried (an
     * old-style universal APK installs anywhere).
     */
    fun downloadFor(manifest: UpdateManifest, abis: Array<String>): Pair<String, String> {
        val wants64 = abis.any { it == "arm64-v8a" }
        if (!wants64) {
            val alt = manifest.urlArmv7
            val sha = manifest.sha256Armv7
            if (alt != null && sha != null) return alt to sha.lowercase()
        }
        return manifest.url to manifest.sha256.lowercase()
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
