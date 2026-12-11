pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
        // Iranian mirror kept as a fallback for restricted networks.
        maven { url = uri("https://maven.myket.ir/") }
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // libadb-android is published on JitPack (used by the Wi-Fi transport).
        maven { url = uri("https://jitpack.io") }
        maven { url = uri("https://maven.myket.ir/") }
    }
}

rootProject.name = "LogBridge"
include(":app")
