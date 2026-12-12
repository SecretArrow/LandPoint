pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        // Maven Central answers GitHub's shared runner IP pool with HTTP 429
        // often enough to stall a whole job (2026-12-12 evening: unit jobs
        // ground for 45-75 minutes inside dependency downloads and were
        // killed at the timeout wall). Both mirrors serve the same artifacts
        // and answer the HEAD probes Gradle resolves with; Central stays as
        // the final authority, osgeo and jitpack only serve their own.
        maven("https://mirrors.cloud.tencent.com/nexus/repository/maven-public/")
        maven("https://repo.huaweicloud.com/repository/maven/")
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven("https://mirrors.cloud.tencent.com/nexus/repository/maven-public/")
        maven("https://repo.huaweicloud.com/repository/maven/")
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
