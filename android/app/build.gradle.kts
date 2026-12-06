import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Telegram's API credentials (my.telegram.org), from local.properties (telegram.apiId,
// telegram.apiHash) or the environment (TELEGRAM_API_ID, TELEGRAM_API_HASH). Never committed;
// without them the build has no Telegram.
val localProperties = Properties().also { properties ->
    rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use { properties.load(it) }
}
fun telegramSetting(property: String, variable: String): String =
    localProperties.getProperty(property) ?: System.getenv(variable) ?: ""
val telegramApiId = telegramSetting("telegram.apiId", "TELEGRAM_API_ID").toIntOrNull() ?: 0
val telegramApiHash = telegramSetting("telegram.apiHash", "TELEGRAM_API_HASH")

// The release key (docs/releasing.md), from local.properties (release.storeFile,
// release.storePassword, release.keyAlias, release.keyPassword) or the environment
// (MESSENFEUR_KEYSTORE, MESSENFEUR_KEYSTORE_PASSWORD, MESSENFEUR_KEY_ALIAS,
// MESSENFEUR_KEY_PASSWORD). Without it the release APK is left unsigned.
fun releaseSetting(property: String, variable: String): String? =
    localProperties.getProperty(property) ?: System.getenv(variable)?.takeIf(String::isNotEmpty)
val releaseStoreFile = releaseSetting("release.storeFile", "MESSENFEUR_KEYSTORE")?.let(::file)

// Whether the app updates itself from GitHub releases (update/Updater.kt). On for the APK
// published on GitHub; a store that updates apps itself (F-Droid) builds with
// -Pmessenfeur.selfUpdate=false, which also leaves out the install permission.
val fdroid = providers.gradleProperty("messenfeur.fdroid").orNull == "true"
val selfUpdate = !fdroid && ((findProperty("messenfeur.selfUpdate") as String? ?: System.getenv("MESSENFEUR_SELF_UPDATE"))
    ?.toBooleanStrictOrNull() ?: true)
val releaseStorePassword = releaseSetting("release.storePassword", "MESSENFEUR_KEYSTORE_PASSWORD")


android {
    namespace = "fr.messenfeur.app"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    // The NDK the core is built with; packaging strips the native libraries with it.
    ndkVersion = "30.0.16248370"

    defaultConfig {
        applicationId = "fr.messenfeur"
        minSdk = 29
        targetSdk = 36
        versionCode = 2
        versionName = "1.0.0-beta.2"
        buildConfigField("boolean", "DEMO", "false")
        buildConfigField("boolean", "SELF_UPDATE", selfUpdate.toString())
        buildConfigField("int", "TELEGRAM_API_ID", telegramApiId.toString())
        buildConfigField("String", "TELEGRAM_API_HASH", "\"$telegramApiHash\"")
    }

    signingConfigs {
        if (releaseStoreFile != null && releaseStorePassword != null) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseSetting("release.keyAlias", "MESSENFEUR_KEY_ALIAS") ?: "messenfeur"
                keyPassword = releaseSetting("release.keyPassword", "MESSENFEUR_KEY_PASSWORD") ?: releaseStorePassword
            }
        }
    }

    buildTypes {
        // Phones only (arm64-v8a) in the published APK; development builds also run on x86_64
        // emulators.
        release {
            ndk { abiFilters += "arm64-v8a" }
            signingConfig = signingConfigs.findByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            applicationIdSuffix = ".debug"
            ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        }
        // Fictional conversations for screenshots (app/src/main/.../demo/DemoContent.kt). It
        // never connects to a service.
        create("demo") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".demo"
            matchingFallbacks += "debug"
            buildConfigField("boolean", "DEMO", "true")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // RingRTC (calls) uses Java APIs newer than minSdk.
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
    }

    androidResources {
        localeFilters += listOf("en", "fr")
    }

    // The install permission, only in release builds that update themselves.
    if (selfUpdate) sourceSets.getByName("release").manifest.srcFile("src/selfUpdate/AndroidManifest.xml")

    val callsSource = if (fdroid) "fdroid" else "signalCalls"
    sourceSets.getByName("main").kotlin.directories.add(file("src/$callsSource/kotlin").path)
    if (fdroid) {
        sourceSets.matching { it.name in setOf("debug", "release", "demo") }.configureEach {
            manifest.srcFile("src/fdroid/AndroidManifest.xml")
        }
    }

    // Wallpapers shared with the iOS app (design/wallpapers/CREDITS.md).
    sourceSets.getByName("main").assets.srcDir(rootProject.file("../design/wallpapers/assets"))
}

dependencies {
    implementation(project(":core"))
    implementation(project(":designsystem"))
    implementation(project(":sms"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.kotlinx.serialization.core)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.coil.gif)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.ui.compose)
    implementation(libs.lottie.compose)
    implementation(libs.photopicker.compose)
    implementation(libs.zxing.core)
    if (!fdroid) implementation(libs.ringrtc)
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    debugImplementation(libs.compose.ui.tooling)
    testImplementation(libs.junit)
    testImplementation(libs.org.json)
}
