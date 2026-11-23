package com.imluckii.cinepair.update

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
)

enum class UpdatePhase { IDLE, CHECKING, AVAILABLE, DOWNLOADING, VERIFYING, READY, INSTALLING, UP_TO_DATE, ERROR }

data class UpdateState(
    val phase: UpdatePhase = UpdatePhase.IDLE,
    val available: UpdateManifest? = null,
    val progress: Float = 0f,
    val error: String? = null,
    val dismissed: Boolean = false,
)
