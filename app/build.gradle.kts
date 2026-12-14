import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

abstract class BundleChangelog : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val changelog: RegularFileProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val banners: DirectoryProperty

    @get:OutputDirectory
    abstract val assets: DirectoryProperty

    @TaskAction
    fun bundle() {
        changelog.get().asFile.copyTo(assets.file("CHANGELOG.md").get().asFile, overwrite = true)
        val bannerAssets = assets.dir("changelog/banners").get().asFile
        bannerAssets.deleteRecursively()
        val root = banners.get().asFile
        for (folder in root.listFiles().orEmpty().filterNot { it.name.startsWith(".") }) {
            require(folder.isDirectory) { "Put release images in changelog/banners/<version>/1.png, not ${folder.name}" }
            val files = folder.listFiles().orEmpty().filterNot { it.name.startsWith(".") }.sortedBy { it.name }
            require(files.size <= 6) { "At most 6 banners are allowed for ${folder.name}" }
            files.forEachIndexed { index, file ->
                require(file.isFile && file.nameWithoutExtension == (index + 1).toString() &&
                    file.extension in setOf("png", "webp", "jpg")) {
                    "Expected ${folder.name}/${index + 1}.png, .webp or .jpg. Number images consecutively from 1."
                }
                require(file.length() in 1L..4L * 1024 * 1024) {
                    "${folder.name}/${file.name} must be between 1 byte and 4 MiB"
                }
                file.copyTo(bannerAssets.resolve(folder.name).resolve(file.name))
            }
        }
    }
}

// The published version lives in exactly one place: version.properties at the repo root.
val releaseProperties = Properties().apply {
    rootProject.file("version.properties").inputStream().use { load(it) }
}
val releaseVersionCode = releaseProperties.getProperty("versionCode").trim().toInt()
val releaseVersionName = releaseProperties.getProperty("versionName").trim()

/**
 * The release key is not in this repository: CI restores it from its secrets and a local
 * release build points TANDEM_KEYSTORE_PATH at a private copy (see signing/README.md). It is
 * optional on purpose: without it a fresh clone can still be built, linted and tested.
 */
val releaseKeystorePath: String? = System.getenv("TANDEM_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }

android {
    namespace = "com.axolet.tandem"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.axolet.tandem"
        minSdk = 26
        targetSdk = 36
        versionCode = providers.gradleProperty("tandemVersionCode").orNull?.toInt() ?: releaseVersionCode
        versionName = providers.gradleProperty("tandemVersionName").orNull ?: releaseVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true
    }
    /**
     * The bundled torrent engine is the whole APK: libtorrent4j ships one native library per
     * ABI and each is 14–16 MB. A universal APK therefore carries ~46 MB of native code a phone
     * can never execute. Per-ABI splits cut the download to roughly a third; the updater picks
     * the right one for the device (see UpdateManager).
     */
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            if (providers.gradleProperty("tandemIncludeX86_64").orNull == "true") {
                include("x86_64")
            }
            isUniversalApk = false
        }
    }
    signingConfigs {
        if (releaseKeystorePath != null) {
            create("release") {
                storeFile = rootProject.file(releaseKeystorePath)
                storePassword = System.getenv("TANDEM_KEYSTORE_PASSWORD") ?: ""
                keyAlias = System.getenv("TANDEM_KEY_ALIAS") ?: "tandem"
                keyPassword = System.getenv("TANDEM_KEY_PASSWORD")
                    ?: System.getenv("TANDEM_KEYSTORE_PASSWORD")
                    ?: ""
            }
        }
    }
    buildTypes {
        // With the key present, debug and release both sign with it, so an APK from the updater
        // can always replace the installed app. Without it, debug keeps Android's own debug key
        // and a release build comes out unsigned; CI's signature check refuses to publish that.
        debug { if (releaseKeystorePath != null) signingConfig = signingConfigs.getByName("release") }
        release {
            if (releaseKeystorePath != null) signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    testOptions { unitTests.isReturnDefaultValues = true }
    lint { abortOnError = true; checkReleaseBuilds = true }
}

androidComponents.onVariants { variant ->
    val bundleChangelog = tasks.register<BundleChangelog>("bundle${variant.name.replaceFirstChar { it.uppercaseChar() }}Changelog") {
        changelog.set(rootProject.layout.projectDirectory.file("CHANGELOG.md"))
        banners.set(rootProject.layout.projectDirectory.dir("changelog/banners"))
        assets.set(layout.buildDirectory.dir("generated/changelog/${variant.name}"))
    }
    variant.sources.assets?.addGeneratedSourceDirectory(bundleChangelog, BundleChangelog::assets)
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.05.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.0")
    implementation("androidx.lifecycle:lifecycle-process:2.9.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.media3:media3-exoplayer:1.7.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.7.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.7.1")
    implementation("androidx.media3:media3-ui:1.7.1")
    implementation("androidx.media3:media3-session:1.7.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt.coil3:coil-compose:3.2.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.2.0")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    implementation("com.google.zxing:core:3.5.3")
    implementation("org.libtorrent4j:libtorrent4j:2.1.0-39")
    runtimeOnly("org.libtorrent4j:libtorrent4j-android-arm64:2.1.0-39")
    runtimeOnly("org.libtorrent4j:libtorrent4j-android-arm:2.1.0-39")
    runtimeOnly("org.libtorrent4j:libtorrent4j-android-x86_64:2.1.0-39")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
