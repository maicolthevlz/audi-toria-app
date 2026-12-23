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
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "auditoria"

include(":app")

// Core domain (Kotlin puro, sin Android).
include(":core:foundation")
include(":core:asset")
include(":core:project")

// Platform adapters.
include(":platform:persistence")

// Media layer (Android).
include(":media:storage")
include(":media:engine")

// Features transversales.
include(":features:media-source")

// Modes.
include(":modes:studio")
include(":modes:video")
include(":modes:audio")
include(":modes:image")
