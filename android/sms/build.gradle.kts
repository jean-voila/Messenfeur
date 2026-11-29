plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "fr.messenfeur.sms"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    defaultConfig { minSdk = 29 }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core.ktx)
    testImplementation(libs.junit)
}
