plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "fr.messenfeur.core"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    ndkVersion = "30.0.16248370"
    defaultConfig {
        minSdk = 29
        consumerProguardFiles("consumer-rules.pro")
    }
    sourceSets.getByName("main") {
        jniLibs.directories.add(layout.buildDirectory.dir("generated/rust/jniLibs").get().asFile.path)
        kotlin.directories.add(layout.buildDirectory.dir("generated/rust/kotlin").get().asFile.path)
    }
}

// The Rust core (../core) is compiled for arm64-v8a and x86_64, and its Kotlin bindings are
// generated, before every build. Cargo only rebuilds what changed.
val rustCore = rootProject.layout.projectDirectory.dir("../core")
val generated = layout.buildDirectory.dir("generated/rust")
val ndkDirectory = androidComponents.sdkComponents.ndkDirectory
val buildRustCore = tasks.register<Exec>("buildRustCore") {
    description = "Builds the Rust core and generates its Kotlin bindings."
    inputs.file(rustCore.file("Cargo.toml"))
    inputs.file(rustCore.file("Cargo.lock")).optional()
    inputs.dir(rustCore.dir("crates"))
    inputs.dir(rustCore.dir("vendor"))
    inputs.dir(rustCore.dir("instagram-go"))
    inputs.file(rootProject.layout.projectDirectory.file("../scripts/core-android.sh"))
    // TDLib, when scripts/tdlib-android.sh built it.
    inputs.files(fileTree(rustCore.dir("target/tdlib/android")))
    outputs.dir(generated)
    environment("ANDROID_NDK_HOME", ndkDirectory.get().asFile.absolutePath)
    commandLine(
        "bash",
        rootProject.layout.projectDirectory.file("../scripts/core-android.sh").asFile.absolutePath,
        generated.get().dir("jniLibs").asFile.absolutePath,
        generated.get().dir("kotlin").asFile.absolutePath,
    )
}
tasks.named("preBuild").configure { dependsOn(buildRustCore) }

dependencies {
    api(libs.kotlinx.coroutines.android)
    implementation(libs.jna) { artifact { type = "aar" } }
    testImplementation(libs.junit)
}
