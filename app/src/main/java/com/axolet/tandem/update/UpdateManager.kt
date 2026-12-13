package com.axolet.tandem.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.axolet.tandem.BuildConfig
import com.axolet.tandem.util.awaitResponse
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request

class UpdateManager(
    private val context: Context,
    private val client: OkHttpClient,
    private val scope: CoroutineScope,
) {
    private val mutableState = MutableStateFlow(UpdateState())
    val state = mutableState.asStateFlow()
    private val json = Json { ignoreUnknownKeys = true }
    private var job: Job? = null
    private var readyFile: File? = null
    private var awaitingPermission = false
    private var clearingCache = false
    private val cacheDirectory: File get() = File(context.cacheDir, "updates")

    val cacheInUse: Boolean
        get() = job?.isActive == true || state.value.phase == UpdatePhase.INSTALLING

    fun check() {
        if (clearingCache || cacheInUse) return
        job = scope.launch {
            mutableState.value = mutableState.value.copy(phase = UpdatePhase.CHECKING, error = null)
            try {
                withContext(Dispatchers.IO) {
                    cacheDirectory.listFiles()?.filter { it != readyFile }?.forEach { it.delete() }
                }
                val manifest = fetchManifest()
                // A package rename or a new signing key makes this a separate app: the installer
                // would refuse it, so nothing is downloaded until the person installs it himself.
                if (UpdatePolicy.requiresMigration(manifest, context.packageName, installedSignerDigests())) {
                    withContext(Dispatchers.IO) { cacheDirectory.deleteRecursively() }
                    readyFile = null
                    val previous = mutableState.value
                    mutableState.value = UpdateState(
                        phase = UpdatePhase.MIGRATION,
                        available = manifest,
                        dismissed = previous.dismissed && previous.available?.versionCode == manifest.versionCode,
                    )
                    return@launch
                }
                val previous = mutableState.value
                val ready = readyFile
                val stillReady = withContext(Dispatchers.IO) {
                    if (ready != null && previous.available != manifest) ready.delete()
                    ready?.isFile == true && previous.available == manifest
                }
                if (!stillReady) readyFile = null
                mutableState.value = if (manifest.versionCode > BuildConfig.VERSION_CODE) {
                    UpdateState(
                        phase = if (stillReady) UpdatePhase.READY else UpdatePhase.AVAILABLE,
                        available = manifest,
                        dismissed = previous.dismissed && previous.available?.versionCode == manifest.versionCode,
                    )
                } else UpdateState(phase = UpdatePhase.UP_TO_DATE)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutableState.value = mutableState.value.copy(phase = UpdatePhase.ERROR, error = e.message ?: "Could not check for updates.")
            }
        }
    }

    /**
     * Fetch the update manifest, trying the current host first and the previous one second.
     * The domain move must never leave installed builds unable to see an update.
     */
    private suspend fun fetchManifest(): UpdateManifest {
        var last: Exception? = null
        for (url in UpdatePolicy.MANIFEST_URLS) {
            try {
                val request = Request.Builder().url(url).header("Cache-Control", "no-cache").build()
                return client.newCall(request).awaitResponse().use { response ->
                    // The client follows redirects, so the address that answered is not
                    // necessarily the one that was asked for.
                    if (!UpdatePolicy.trustedManifestUrl(request.url, response.request.url)) {
                        throw IOException("Invalid update manifest.")
                    }
                    if (!response.isSuccessful) throw IOException("Update check unavailable (${response.code}).")
                    val body = response.body ?: throw IOException("Empty update response.")
                    if (body.contentLength() > 64 * 1024) throw IOException("Invalid update manifest.")
                    val value = withContext(Dispatchers.IO) {
                        val source = body.source()
                        if (source.request(64 * 1024 + 1L)) throw IOException("Invalid update manifest.")
                        source.readUtf8().trim()
                    }
                    UpdatePolicy.validate(json.decodeFromString<UpdateManifest>(value))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                last = e
            }
        }
        throw IOException("Could not check for updates. Retry when you are back online.", last)
    }

    fun download() {
        if (clearingCache || cacheInUse) return
        // A different app identity cannot be installed over this build; the sheet offers the page.
        if (state.value.phase == UpdatePhase.MIGRATION) return
        val manifest = state.value.available ?: return
        val (url, expectedSha) = UpdatePolicy.downloadFor(manifest, android.os.Build.SUPPORTED_ABIS)
        if (state.value.phase == UpdatePhase.READY && readyFile?.exists() == true) { install(); return }
        job = scope.launch {
            val directory = cacheDirectory
            val partial = File(directory, "update-${manifest.versionCode}.part")
            val target = File(directory, "update-${manifest.versionCode}.apk")
            mutableState.value = state.value.copy(phase = UpdatePhase.DOWNLOADING, progress = 0f, error = null, dismissed = false)
            try {
                withContext(Dispatchers.IO) {
                    directory.mkdirs()
                    directory.listFiles()?.forEach { it.delete() }
                    val request = Request.Builder().url(url)
                        .cacheControl(CacheControl.Builder().noStore().build())
                        .build()
                    client.newCall(request).awaitResponse().use { response ->
                        if (!response.isSuccessful || !response.request.url.isHttps) throw IOException("Could not download this update (${response.code}).")
                        val body = response.body ?: throw IOException("The update download was empty.")
                        val total = body.contentLength()
                        if (total > UpdatePolicy.MAX_APK_BYTES) throw IOException("The update is larger than expected.")
                        if (total > directory.usableSpace) throw IOException("Free some space on this phone to download the update.")
                        val digest = MessageDigest.getInstance("SHA-256")
                        var received = 0L
                        var lastProgressAt = 0L
                        body.byteStream().use { input ->
                            partial.outputStream().use { output ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    received += count
                                    if (received > UpdatePolicy.MAX_APK_BYTES) throw IOException("The update is larger than expected.")
                                    output.write(buffer, 0, count)
                                    digest.update(buffer, 0, count)
                                    val now = System.nanoTime()
                                    if (total > 0 && (now - lastProgressAt >= 100_000_000 || received == total)) {
                                        mutableState.value = state.value.copy(progress = (received.toFloat() / total).coerceIn(0f, 1f))
                                        lastProgressAt = now
                                    }
                                }
                            }
                        }
                        if (total > 0 && total != received) throw IOException("The download was interrupted. Try again.")
                        mutableState.value = state.value.copy(phase = UpdatePhase.VERIFYING, progress = 1f)
                        val actual = digest.digest().joinToString("") { "%02x".format(it) }
                        if (actual != expectedSha) throw IOException("Checksum did not match. The APK was discarded; try again.")
                    }
                    verifyPackage(partial, manifest)
                    if (target.exists() && !target.delete()) throw IOException("Could not replace the previous update.")
                    if (!partial.renameTo(target)) throw IOException("Could not save the verified update.")
                }
                readyFile = target
                // READY is a resting state: the popup shows Install and the user chooses when
                // the system installer takes over, instead of it appearing behind their back.
                mutableState.value = state.value.copy(phase = UpdatePhase.READY, progress = 1f)
            } catch (e: CancellationException) {
                withContext(NonCancellable + Dispatchers.IO) { partial.delete() }
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.IO) { partial.delete() }
                mutableState.value = state.value.copy(phase = UpdatePhase.ERROR, error = e.message ?: "Update download failed.")
            }
        }
    }

    suspend fun clearCache(): Boolean {
        if (clearingCache || cacheInUse) return false
        clearingCache = true
        return try {
            val cleared = withContext(Dispatchers.IO) { cacheDirectory.deleteRecursively() }
            if (cleared) {
                readyFile = null
                awaitingPermission = false
                if (state.value.phase == UpdatePhase.READY) {
                    mutableState.value = state.value.copy(phase = UpdatePhase.AVAILABLE, progress = 0f)
                }
            }
            cleared
        } finally {
            clearingCache = false
        }
    }

    /**
     * SHA-256 digests of every certificate this installation trusts, including the rotation
     * history, so a key rotated with a signing lineage still matches the manifest.
     */
    @Suppress("DEPRECATION")
    private fun installedSignerDigests(): List<String> {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        return context.packageManager.getPackageInfo(context.packageName, flags).certificates()
            .map { signature ->
                MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).joinToString("") { "%02x".format(it) }
            }
            .distinct()
    }

    /** The certificates that signed this APK plus, on Android 9+, its rotation history. */
    @Suppress("DEPRECATION")
    private fun PackageInfo.certificates(): List<Signature> {
        if (Build.VERSION.SDK_INT >= 28) {
            val signing = signingInfo ?: return emptyList()
            return signing.apkContentsSigners.orEmpty().toList() + signing.signingCertificateHistory.orEmpty().toList()
        }
        return signatures.orEmpty().toList()
    }

    @Suppress("DEPRECATION")
    private fun verifyPackage(file: File, manifest: UpdateManifest) {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val downloaded = context.packageManager.getPackageArchiveInfo(file.absolutePath, flags)
            ?: throw IOException("The downloaded file is not a valid APK.")
        val installed = context.packageManager.getPackageInfo(context.packageName, flags)
        val code = if (Build.VERSION.SDK_INT >= 28) downloaded.longVersionCode else downloaded.versionCode.toLong()
        if (downloaded.packageName != context.packageName || code != manifest.versionCode.toLong())
            throw IOException("The APK does not match this app or update version.")
        // One shared certificate is enough: an ordinary update signs with the same key, and a
        // rotated key signs with an ancestor this installation still trusts. The Android
        // installer verifies the lineage itself before it replaces anything.
        val trusted = installed.certificates()
        val offered = downloaded.certificates()
        if (trusted.isEmpty() || offered.none { candidate -> trusted.any { it == candidate } })
            throw IOException("The APK was signed with a different key. It cannot update this installation.")
    }

    fun install() {
        if (clearingCache) return
        val file = readyFile?.takeIf { it.exists() } ?: return
        try {
            if (!context.packageManager.canRequestPackageInstalls()) {
                awaitingPermission = true
                context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            }
            awaitingPermission = false
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
            context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
            mutableState.value = state.value.copy(phase = UpdatePhase.INSTALLING)
        } catch (e: Exception) {
            mutableState.value = state.value.copy(phase = UpdatePhase.ERROR, error = "Could not open the Android installer: ${e.message}")
        }
    }

    /** The download page for a release the installer cannot upgrade in place. */
    fun openPage() {
        val url = state.value.available?.pageUrl?.takeIf { it.isNotBlank() } ?: UpdatePolicy.INSTALL_PAGE
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            mutableState.value = mutableState.value.copy(error = null)
        } catch (e: Exception) {
            mutableState.value = mutableState.value.copy(error = "Could not open the download page: ${e.message}")
        }
    }

    fun onResume() {
        if (awaitingPermission && context.packageManager.canRequestPackageInstalls()) install()
        // Coming back without a new build means the installer was cancelled: offer it again.
        if (state.value.phase == UpdatePhase.INSTALLING && readyFile?.exists() == true) {
            mutableState.value = state.value.copy(phase = UpdatePhase.READY)
        }
    }
    fun dismiss() { mutableState.value = state.value.copy(dismissed = true) }
    fun close() { job?.cancel() }
}
