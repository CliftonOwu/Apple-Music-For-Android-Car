import java.security.KeyStore
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.dagger.hilt.android")
    id("com.google.devtools.ksp")
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) load(f.inputStream())
}

// One release definition also supplies packaging, website metadata and delivery checks.
val releaseVersion = Properties().apply {
    rootProject.file("release-version.properties").inputStream().use { load(it) }
}

// Short git commit the build was cut from — shown next to the version and used by the beta updater to
// tell whether the rolling "dev" prerelease is a different build than the one running. Configuration-cache
// safe via providers.exec; falls back to "unknown" outside a git checkout (e.g. a source tarball).
val gitSha: String = providers.exec {
    commandLine("git", "rev-parse", "--short", "HEAD")
    isIgnoreExitValue = true
}.standardOutput.asText.map { it.trim() }.orElse("unknown").get().ifBlank { "unknown" }

/**
 * One signing key for every build.
 *
 * `signingConfigs.debug` resolves the key through AGP's own idea of `~/.android`, which on CI
 * silently generated a *new* certificate on every run — so each release installed as a different
 * app and the in-app update could never overwrite the installed one (INSTALL_FAILED_UPDATE_INCOMPATIBLE
 * after a download that reached 100%). This reads the key from an explicit path instead, and takes
 * the store type and alias out of the file itself, because it may be a PKCS12 export or a JKS.
 */
val pinnedKeystoreFile = File(
    System.getenv("AMTV_KEYSTORE_PATH") ?: System.getProperty("user.home") + "/.android/debug.keystore"
)
val pinnedKeystorePassword = System.getenv("AMTV_KEYSTORE_PASSWORD") ?: "android"
/** (storeType, alias) of the first key found, or null when there is no usable key at that path. */
val pinnedKeystoreKey: Pair<String, String>? = pinnedKeystoreFile.takeIf { it.isFile }?.let { file ->
    listOf("PKCS12", "JKS").firstNotNullOfOrNull { type ->
        runCatching {
            val store = KeyStore.getInstance(type)
            file.inputStream().use { input -> store.load(input, pinnedKeystorePassword.toCharArray()) }
            store.aliases().toList().firstOrNull()?.let { alias: String -> type to alias }
        }.getOrNull()
    }
}

/**
 * The SE build is a separate delivery channel and is signed with its own key.
 *
 * A different certificate means Android will never let one channel install over the other
 * (INSTALL_FAILED_UPDATE_INCOMPATIBLE): switching builds is an explicit uninstall, and each
 * channel's in-app update only accepts APKs signed by its own key.
 */
val seKeystoreFile = File(
    System.getenv("AMTV_KEYSTORE_SE_PATH") ?: System.getProperty("user.home") + "/.android/se-signing.p12"
)
val seKeystorePassword = System.getenv("AMTV_KEYSTORE_SE_PASSWORD") ?: "android"
val seKeystoreKey: Pair<String, String>? = seKeystoreFile.takeIf { it.isFile }?.let { file ->
    listOf("PKCS12", "JKS").firstNotNullOfOrNull { type ->
        runCatching {
            val store = KeyStore.getInstance(type)
            file.inputStream().use { input -> store.load(input, seKeystorePassword.toCharArray()) }
            store.aliases().toList().firstOrNull()?.let { alias: String -> type to alias }
        }.getOrNull()
    }
}

android {
    namespace = "com.applemusicktv"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.applemusic.lavande"
        minSdk = 23
        targetSdk = 35
        // GeckoView is the fallback browser for head units whose WebView was stripped from
        // the system image. It ships as ~90 MB of native code per ABI, so only the two ARM
        // ones are packaged; a car unit is never x86.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
        versionCode = releaseVersion.getProperty("versionCode").toInt()
        versionName = releaseVersion.getProperty("versionName")
        buildConfigField("String", "UPDATE_BASE_URL", "\"https://applemusictv.pages.dev\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Set your proxy server IP here
        // Proxy server URL. Set `proxyBaseUrl` in local.properties (gitignored)
        // to your machine's LAN IP, e.g. http://192.168.1.50:3000/. Falls back
        // to the Android-emulator host loopback. Also overridable in the Dev menu.
        val proxyBaseUrl = localProps.getProperty("proxyBaseUrl") ?: "http://10.0.2.2:3000/"
        buildConfigField("String", "PROXY_BASE_URL", "\"$proxyBaseUrl\"")
        buildConfigField("String", "GIT_SHA", "\"$gitSha\"")
    }

    signingConfigs {
        // Only when a key is actually reachable: a signing config without a store file breaks
        // every task, including the ones that never sign anything.
        if (pinnedKeystoreKey != null) {
            create("pinned") {
                storeFile = pinnedKeystoreFile
                storeType = pinnedKeystoreKey.first
                storePassword = pinnedKeystorePassword
                keyAlias = pinnedKeystoreKey.second
                keyPassword = System.getenv("AMTV_KEY_PASSWORD") ?: pinnedKeystorePassword
            }
        }
        if (seKeystoreKey != null) {
            create("se") {
                storeFile = seKeystoreFile
                storeType = seKeystoreKey.first
                storePassword = seKeystorePassword
                keyAlias = seKeystoreKey.second
                keyPassword = System.getenv("AMTV_KEY_PASSWORD_SE") ?: seKeystorePassword
            }
        }
    }

    // Which key a variant is signed with is a property of the channel, not of the build type.
    val fullReleaseSigning = if (pinnedKeystoreKey != null)
        signingConfigs.getByName("pinned") else signingConfigs.getByName("debug")
    // A clone without the SE key still builds; CI verifies the certificate before publishing.
    val seReleaseSigning = if (seKeystoreKey != null)
        signingConfigs.getByName("se") else fullReleaseSigning

    /**
     * Two delivery channels from one source tree:
     *  - `full` packs the GeckoView engine (~300 MB) and can sign in anywhere;
     *  - `se` packs no engine (a few MB) and needs the device's own Android System WebView.
     * Each has its own signing key, its own update tag and its own APK name prefix, so a
     * release of one can never be offered to the other.
     */
    flavorDimensions += "engine"
    productFlavors {
        create("full") {
            dimension = "engine"
            signingConfig = fullReleaseSigning
            buildConfigField("String", "UPDATE_TAG", "\"latest\"")
            buildConfigField("String", "APK_PREFIX", "\"Apple_Music_Car_\"")
        }
        create("se") {
            dimension = "engine"
            signingConfig = seReleaseSigning
            buildConfigField("String", "UPDATE_TAG", "\"latest-se\"")
            buildConfigField("String", "APK_PREFIX", "\"Apple_Music_Car_SE_\"")
        }
    }

    buildTypes {
        getByName("release") {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            // Signing comes from the flavor above: the two channels must carry different
            // certificates; see the SE keystore comment at the top of this file.
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    lint {
        // lifecycle 2.8.6's checker is binary-incompatible with this Kotlin UAST.
        // This app uses StateFlow, not MutableLiveData; keep all other lint checks enabled.
        disable += "NullSafeMutableLiveData"
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.systemProperty("amtv.test.artifacts", project.layout.buildDirectory.dir("test-artifacts").get().asFile.absolutePath)
            System.getenv("ROBOLECTRIC_DEPENDENCY_DIR")?.let { dir ->
                it.systemProperty("robolectric.offline", "true")
                it.systemProperty("robolectric.dependency.dir", dir)
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging { resources.excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF" }
    packaging {
        resources.excludes += setOf(
            "org/bouncycastle/pqc/crypto/picnic/lowmcL1.bin.properties",
            "org/bouncycastle/pqc/crypto/picnic/lowmcL3.bin.properties",
            "org/bouncycastle/pqc/crypto/picnic/lowmcL5.bin.properties"
        )
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14")
    testImplementation("androidx.compose.ui:ui-test-junit4:1.10.3")
    // tv-foundation 1.0.0 resolves Compose UI 1.10.3; keep device-test APIs aligned.
    androidTestImplementation("androidx.compose.ui:ui-test-junit4:1.10.3")
    androidTestImplementation("androidx.test:runner:1.6.2")
    debugImplementation("androidx.compose.ui:ui-test-manifest:1.10.3")

    val composeBom = platform("androidx.compose:compose-bom:2024.09.00")
    implementation(composeBom)

    // TV
    implementation("androidx.tv:tv-foundation:1.0.0")
    implementation("androidx.tv:tv-material:1.0.0")

    // Compose
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.runtime:runtime")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")

    // Lifecycle
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.activity:activity-compose:1.9.2")

    // Navigation
    implementation("androidx.navigation:navigation-compose:2.8.1")
    implementation("androidx.hilt:hilt-navigation-compose:1.2.0")

    implementation("org.bouncycastle:bcprov-jdk18on:1.78.1")
    // Media3
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.4.1")
    implementation("androidx.media3:media3-session:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
    // FFmpeg audio decoder extension, built from media3 1.4.1 source for armeabi-v7a.
    // Native lib lives in src/main/jniLibs; these are just the FfmpegAudioRenderer
    // classes. Gives on-device HE-AAC decoding that matches the proxy (kills chop).
    implementation(files("libs/media3-ffmpeg.jar"))

    // Browser engine fallback, used only when the device has no system WebView at all.
    // Gecko is a full browser: this is the reason the full APK is large, and it is the one
    // dependency the SE channel leaves out.
    // 136 on purpose: from 137 onwards GeckoView depends on androidx.media3 1.11, which
    // requires compileSdk 37, and that would drag the whole app (and the media3 the
    // player already uses) up with it. 136 still uses ExoPlayer2.
    "fullImplementation"("org.mozilla.geckoview:geckoview:136.0.20250317200840")

    // Network
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-moshi:2.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")
    implementation("com.squareup.moshi:moshi-kotlin:1.15.1")
    ksp("com.squareup.moshi:moshi-kotlin-codegen:1.15.1")

    // Images
    implementation("io.coil-kt:coil-compose:2.7.0")

    // Palette (artwork → accent color)
    implementation("androidx.palette:palette-ktx:1.0.0")

    // AppCompat (for theme)
    implementation("androidx.appcompat:appcompat:1.7.0")

    // DI
    implementation("com.google.dagger:hilt-android:2.56")
    ksp("com.google.dagger:hilt-compiler:2.56")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
