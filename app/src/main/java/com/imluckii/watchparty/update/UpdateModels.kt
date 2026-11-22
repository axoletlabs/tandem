package com.imluckii.watchparty.update

import kotlinx.serialization.Serializable

@Serializable
data class UpdateManifest(
    val versionCode: Int,
    val versionName: String,
    val url: String,
    val sha256: String,
    val changelog: String,
)

enum class UpdatePhase { IDLE, CHECKING, AVAILABLE, DOWNLOADING, READY, UP_TO_DATE, ERROR }

data class UpdateState(
    val phase: UpdatePhase = UpdatePhase.IDLE,
    val available: UpdateManifest? = null,
    val progress: Float = 0f,
    val error: String? = null,
    val dismissed: Boolean = false,
)
