package com.imluckii.watchparty

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.imluckii.watchparty.update.UpdateManager
import com.imluckii.watchparty.update.UpdateManifest
import com.imluckii.watchparty.update.UpdatePhase
import com.imluckii.watchparty.update.UpdatePolicy
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UpdateDownloadTest {
    @Test fun checksumFailureDiscardsApkBeforeOpeningInstaller(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val manifest = UpdateManifest(BuildConfig.VERSION_CODE + 1, "test", "https://stremio.imlucky.me/apk/native-test.apk", "a".repeat(64), "Test update")
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val content = if (request.url.toString() == UpdatePolicy.MANIFEST_URL) Json.encodeToString(manifest) else "invalid apk bytes"
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(content.toResponseBody()).build()
        }.build()
        val manager = UpdateManager(context, client, scope)
        try {
            manager.check()
            withTimeout(5_000) { manager.state.first { it.phase == UpdatePhase.AVAILABLE } }
            // The check's Job finishes just after publishing AVAILABLE.
            delay(100)
            manager.download()
            val failed = withTimeout(5_000) { manager.state.first { it.phase == UpdatePhase.ERROR } }
            assertTrue(failed.error!!.contains("Checksum"))
            assertFalse(File(context.cacheDir, "updates/update-${manifest.versionCode}.apk").exists())
            assertFalse(File(context.cacheDir, "updates/update-${manifest.versionCode}.part").exists())
        } finally { manager.close(); scope.cancel() }
    }
}
