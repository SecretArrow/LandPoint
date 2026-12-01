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
        maven("https://repo.osgeo.org/repository/release/")
        maven("https://jitpack.io")
    }
}

rootProject.name = "LandPoint"
include(":app")
// Macrobenchmark + Baseline Profile producer (Phase 8, ADR-010). A com.android.test
// module: it builds a self-instrumenting APK against :app's benchmark variant.
include(":benchmark")
