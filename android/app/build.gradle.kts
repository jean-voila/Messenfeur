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


android {
    namespace = "fr.messenfeur.app"
    compileSdk { version = release(37) { minorApiLevel = 2 } }

    defaultConfig {
        applicationId = "fr.messenfeur"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        buildConfigField("boolean", "DEMO", "false")
        buildConfigField("int", "TELEGRAM_API_ID", telegramApiId.toString())
        buildConfigField("String", "TELEGRAM_API_HASH", "\"$telegramApiHash\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            applicationIdSuffix = ".debug"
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
    implementation(libs.ringrtc)
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    debugImplementation(libs.compose.ui.tooling)
    testImplementation(libs.junit)
}
