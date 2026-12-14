package com.axolet.tandem

import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** TV presence: the leanback launcher entry, the banner, and that the real activity opens on a TV. */
@RunWith(AndroidJUnit4::class)
class TvDeviceTest {
    @Test
    fun manifestDeclaresLeanbackLauncherBannerAndTvDetection() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val pm = context.packageManager
        val leanbackIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
            setPackage(context.packageName)
        }
        val activities = pm.queryIntentActivities(leanbackIntent, PackageManager.MATCH_ALL)
        assertTrue(
            "MainActivity must declare LEANBACK_LAUNCHER, found ${activities.map { it.activityInfo.name }}",
            activities.any { it.activityInfo.name.endsWith("MainActivity") },
        )
        val phoneIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            setPackage(context.packageName)
        }
        assertTrue(
            "The phone launcher entry must stay",
            pm.queryIntentActivities(phoneIntent, PackageManager.MATCH_ALL).any { it.activityInfo.name.endsWith("MainActivity") },
        )
        val appInfo = pm.getApplicationInfo(context.packageName, 0)
        assertTrue("Application must declare a TV banner drawable", appInfo.banner != 0)

        // The real activity boots on the television without crashing.
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity -> assertTrue(isTvDevice(activity)) }
        }
    }
}
