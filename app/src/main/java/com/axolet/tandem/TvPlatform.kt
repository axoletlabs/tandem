package com.axolet.tandem

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration

/** True when running on an Android TV, Google TV or Fire TV television device. */
fun isTvDevice(context: Context): Boolean = isTvDevice(
    hasLeanback = context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK),
    uiMode = context.resources.configuration.uiMode,
)

internal fun isTvDevice(hasLeanback: Boolean, uiMode: Int): Boolean =
    hasLeanback || (uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION

/** Platform value reported in telemetry batches. */
internal fun telemetryPlatform(isTv: Boolean): String = if (isTv) "tv" else "android"
