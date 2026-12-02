// Macrobenchmark + Baseline Profile module (Phase 8 of docs/IMPLEMENTATION_PLAN.md,
// budgets in ADR-010).
//
// This is a com.android.test module, not an application: it builds a
// self-instrumenting APK that drives :app on a device and measures it. The two
// benchmarks (ColdStartupBenchmark, ScrollFramesBenchmark) back the ADR-010
// gates; BaselineProfileGenerator produces the profile shipped as
// app/src/main/baseline-prof.txt. Nothing here runs without an emulator — the
// manually dispatched .github/workflows/benchmark.yml is where the measurements
// happen, because benchmark numbers on shared CI runners are too noisy to gate
// a merge on (ADR-010's tolerance-band note).
plugins {
    alias(libs.plugins.android.test)
    alias(libs.plugins.kotlin.android)
    // Registers this module as a baseline profile producer: :app's
    // generateBaselineProfile task runs this module's BaselineProfileRule tests
    // against the app and writes the merged profile into the app's sources.
    alias(libs.plugins.androidx.baselineprofile)
    alias(libs.plugins.ktlint)
    alias(libs.plugins.detekt)
}

android {
    namespace = "com.landpoint.app.benchmark"
    compileSdk = 35

    defaultConfig {
        minSdk = 24
        targetSdk = 35
        // The runner that understands Macrobenchmark's process control (kill,
        // compile, reset ART state between iterations). The plain
        // AndroidJUnitRunner would run the tests but not the measurement
        // discipline around them.
        testInstrumentationRunner = "androidx.benchmark.junit4.AndroidBenchmarkRunner"
    }

    // The `benchmark` build type is paired by name with :app's own `benchmark`
    // build type — that is how the com.android.test plugin knows which app
    // variant to install and measure. Non-debuggable is a hard requirement, not
    // a preference: Macrobenchmark refuses to measure a debuggable process,
    // because the debugger's presence dominates every number it would collect.
    // The debug signing key stands in for the release key so the APK installs
    // without release credentials — a measurement build never leaves CI.
    buildTypes {
        create("benchmark") {
            isDebuggable = false
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }

    // Everything this module measures lives in :app, and the APK it produces is
    // the instrument itself (self-instrumenting) rather than a second app that
    // would have to coordinate with the target over Binder.
    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true

    // Same JVM target as :app. Without it javac defaults to 1.8 while Kotlin
    // picks up the daemon's JVM (21), and the mixed compilation of this module
    // fails the target-consistency check before a single line of benchmark
    // code compiles.
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

// Variant control, and why it is a blacklist on `debug` rather than a
// whitelist on `benchmark`: the baseline profile producer plugin creates
// extended build types in this module as it needs them (the nonMinified clones
// of the app's non-debuggable build types), and a whitelist would silently
// disable whatever it created, failing the consumer's configuration. `debug`
// stays disabled deliberately — the repo's bare `./gradlew assembleDebug`
// invocations (e2e, nightly) must not quietly grow a second APK to build.
androidComponents {
    beforeVariants(selector().all()) {
        it.enabled = it.buildType != "debug"
    }
}

// No baselineProfile { } block here on purpose: the plugin defaults to
// generating against a device the caller has already connected, and
// .github/workflows/benchmark.yml boots that emulator itself with the same AVD
// recipe as the e2e job. Adding a Gradle managed device would make
// generateBaselineProfile download and boot a second system image per run.

dependencies {
    // Both rule classes this module uses ship in this one artifact:
    // MacrobenchmarkRule for the two benchmarks, BaselineProfileRule for the
    // profile generator.
    implementation(libs.androidx.benchmark.macro.junit4)
    // The runner annotation the official macrobenchmark sample puts on every
    // benchmark class (@RunWith(AndroidJUnit4::class)) so JUnit4 wires the
    // tests into the instrumentation the AndroidBenchmarkRunner hosts. The
    // benchmark artifact does not pull it in transitively.
    implementation(libs.androidx.test.junit)
}

// Same gates as :app, reading the same committed configuration, so a new module
// cannot be a place where style or smell rules quietly stop applying.
ktlint {
    version.set(libs.versions.ktlintCli.get())
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(files("$rootDir/config/detekt/detekt.yml"))
    baseline = file("$rootDir/config/detekt/baseline.xml")
    parallel = false
}
