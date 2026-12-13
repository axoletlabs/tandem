package com.axolet.tandem.update

import java.io.File
import java.security.MessageDigest
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object UpdatePolicy {
    val MANIFEST_URLS = listOf("https://tandem.axolet.com/apk/latest.json")
    const val MANIFEST_URL = "https://tandem.axolet.com/apk/latest.json"
    const val MAX_APK_BYTES = 250L * 1024 * 1024

    /** Used when a release needs a manual install and its manifest names no page of its own. */
    const val INSTALL_PAGE = "https://tandem.axolet.com/"

    private val PACKAGE_NAME = Regex("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+")
    private val SHA256 = Regex("(?i)[0-9a-f]{64}")

    /**
     * Whether a response may be read as the update manifest. Redirects are followed, so the
     * address that answered is not necessarily the one that was asked for. Only the manifest's
     * own host, over HTTPS, gets to describe an update: a hop to another host or down to plain
     * HTTP means somebody else is answering.
     */
    fun trustedManifestUrl(requested: okhttp3.HttpUrl, answered: okhttp3.HttpUrl): Boolean =
        answered.isHttps && answered.host == requested.host

    fun validate(manifest: UpdateManifest): UpdateManifest {
        require(manifest.versionCode > 0) { "Invalid update version." }
        require(manifest.versionName.isNotBlank() && manifest.versionName.length <= 80) { "Invalid update version name." }
        require(manifest.sha256.matches(SHA256)) { "The update has no valid SHA-256 checksum." }
        val url = manifest.url.toHttpUrlOrNull()
        require(url?.isHttps == true && url.username.isEmpty() && url.password.isEmpty()) { "The update must use a secure HTTPS download." }
        manifest.urlArmv7?.let { raw ->
            val alt = raw.toHttpUrlOrNull()
            require(alt?.isHttps == true && alt.username.isEmpty() && alt.password.isEmpty()) { "The 32-bit update must use a secure HTTPS download." }
            // Checked like the main one: a malformed value here would otherwise fail every
            // 32-bit update at the end of the download, with nothing the server could see.
            require(manifest.sha256Armv7?.matches(SHA256) == true) { "The 32-bit update has no valid SHA-256 checksum." }
        }
        manifest.packageName?.let { name ->
            require(name.length <= 200 && PACKAGE_NAME.matches(name)) { "The update names an invalid app package." }
        }
        require((manifest.packageName == null) == (manifest.signerSha256 == null)) { "The update names half an app identity." }
        manifest.signerSha256?.let { digest ->
            require(digest.matches(SHA256)) { "The update names an invalid signing certificate." }
        }
        manifest.pageUrl?.let { raw ->
            val page = raw.toHttpUrlOrNull()
            require(page?.isHttps == true && page.username.isEmpty() && page.password.isEmpty()) { "The update page must be a secure HTTPS address." }
        }
        require(manifest.changelog.length <= 32_000) { "Update notes are too large." }
        return manifest.copy(
            sha256 = manifest.sha256.lowercase(),
            sha256Armv7 = manifest.sha256Armv7?.lowercase(),
            signerSha256 = manifest.signerSha256?.lowercase(),
            banner = null,
            banners = manifest.banners.ifEmpty { listOfNotNull(manifest.banner) }.take(6).filter { raw ->
                val image = raw.toHttpUrlOrNull()
                image?.isHttps == true && image.username.isEmpty() && image.password.isEmpty()
            },
        )
    }

    /**
     * True when this release is a different app identity and the Android installer would refuse
     * it. Checked before anything is downloaded, so a package rename or a new signing key is
     * explained instead of failing at the end of a 30 MB download.
     *
     * [signerDigests] are the SHA-256 digests of the installed app's signing certificates,
     * including the rotation history. A rotated key still matches through its lineage root.
     */
    fun requiresMigration(manifest: UpdateManifest, packageName: String, signerDigests: List<String>): Boolean {
        manifest.packageName?.let { if (it != packageName) return true }
        manifest.signerSha256?.let { claimed ->
            if (signerDigests.isNotEmpty() && signerDigests.none { it.equals(claimed, ignoreCase = true) }) return true
        }
        return false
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
