pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

if (providers.gradleProperty("messenfeur.fdroid").orNull != "true") {
    apply(from = "signal-calls.settings.gradle.kts")
}

rootProject.name = "Messenfeur"
include(":app", ":core", ":designsystem", ":sms")
