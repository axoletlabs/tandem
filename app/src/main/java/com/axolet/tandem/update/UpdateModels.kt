package com.axolet.tandem.update

import kotlinx.serialization.Serializable

@Serializable
data class UpdateManifest(
    val versionCode: Int,
    val versionName: String,
    val url: String,
    val sha256: String,
    val changelog: String,
    /** arm64 download; absent when the release only ships one ABI. */
    val urlArm64: String? = null,
    val sha256Arm64: String? = null,
    /** 32-bit ARM download, for phones that cannot run the arm64 split. */
    val urlArmv7: String? = null,
    val sha256Armv7: String? = null,
    /**
     * The package this release installs as. Present only when the app identity matters: a build
     * with another package name is a separate app and Android cannot install it over this one.
     * Old manifests omit it and are treated as the same app.
     */
    val packageName: String? = null,
    /**
     * SHA-256 of the release signing certificate. When the key is rotated this is the lineage
     * root, which the installed build still trusts; a build signed by an unrelated key cannot
     * replace it.
     */
    val signerSha256: String? = null,
    /** Where to send a person when this release cannot be installed as an update. */
    val pageUrl: String? = null,
    val banner: String? = null,
    val banners: List<String> = emptyList(),
)

/**
 * `MIGRATION` means the new build is a different app identity (package or signing key), so the
 * Android installer refuses it. Nothing is downloaded; the sheet explains and offers the page.
 */
enum class UpdatePhase { IDLE, CHECKING, AVAILABLE, DOWNLOADING, VERIFYING, READY, INSTALLING, UP_TO_DATE, ERROR, MIGRATION }

data class UpdateState(
    val phase: UpdatePhase = UpdatePhase.IDLE,
    val available: UpdateManifest? = null,
    val progress: Float = 0f,
    val error: String? = null,
    val dismissed: Boolean = false,
)
