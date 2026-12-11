import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    // Dependency injection (Phase 10, ADR-012). Runs through KSP, never kapt:
    // the app compiles on Kotlin 2.0.21, which kapt cannot carry without the
    // build-time cost ADR-003 rejected in the first place.
    alias(libs.plugins.hilt)
    alias(libs.plugins.ktlint)
    alias(libs.plugins.detekt)
    alias(libs.plugins.kover)
    // Screenshot regression (Phase 7). The plugin adds recordRoborazziDebug,
    // verifyRoborazziDebug and compareRoborazziDebug on top of the existing
    // testDebugUnitTest suite; the captures themselves live in
    // app/src/test/java/com/landpoint/app/ui/screenshot/ and their committed
    // baselines in app/src/test/screenshots/. CI runs them from
    // .github/workflows/screenshot.yml.
    alias(libs.plugins.roborazzi)
    // Baseline profile consumer (Phase 8, ADR-010). Pairs with the producer
    // wired below (baselineProfile(project(":benchmark"))): it adds the
    // generateBaselineProfile task that runs :benchmark's generator on a device
    // and merges the result into app/src/main/baseline-prof.txt. The task only
    // runs from .github/workflows/benchmark.yml; nothing on a normal build path
    // touches it.
    alias(libs.plugins.androidx.baselineprofile)
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
    if (keystorePropsFile.exists()) keystorePropsFile.inputStream().use { load(it) }
}

// The crash-report collector's URL (ADR-011), passed as -PacraEndpoint=... by
// the maintainer's own release invocation. Empty by default, so ordinary builds
// carry the reporting code with no destination and the Settings switch stays
// disabled with a note saying why — nobody can be opted into a collector they
// cannot see the address of.
val acraEndpoint = (project.findProperty("acraEndpoint") as String?) ?: ""

android {
    namespace = "com.landpoint.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.landpoint.app"
        minSdk = 24
        targetSdk = 35
        // CI (release.yml) passes -PlpVersionCode=<commit count> and
        // -PlpVersionName=<tag> so the numbers follow the history; a local
        // invocation without them falls back to these.
        versionCode = (project.findProperty("lpVersionCode") as String?)?.toInt() ?: 10
        versionName = (project.findProperty("lpVersionName") as String?) ?: "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        resourceConfigurations += listOf("en", "in")
        // Opt-in crash reporting (ADR-011). Read by CrashReporting, which keeps
        // ACRA uninitialised while this is blank.
        buildConfigField("String", "ACRA_ENDPOINT", "\"$acraEndpoint\"")
    }

    signingConfigs {
        if (keystoreProps.isNotEmpty()) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (keystoreProps.isNotEmpty()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        // Macrobenchmark target (Phase 8, ADR-010). Additive by design: debug
        // and release above keep their exact semantics, and no root-level
        // assemble task builds this variant — only :benchmark's benchmark
        // variant pairs with it by name. It mirrors release's R8 settings so
        // measured startup and frame numbers include the same code shape users
        // run, with two deliberate exceptions: the debug signing key (so the
        // measurement APK installs without release credentials) and the lack
        // of an applicationIdSuffix (so benchmarks can name the package they
        // drive).
        create("benchmark") {
            matchingFallbacks += listOf("release")
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    // MapLibre and SQLCipher both ship native code for four ABIs, and a single APK
    // carrying all eight libraries is roughly twice the size any one phone can use.
    // Split them, and keep a universal APK as well: these builds are sideloaded from
    // a GitHub release, so somebody who does not know their ABI needs one download
    // that simply works. versionCode is deliberately the SAME across every split —
    // there is no Play Store here to order them, and distinct codes would make
    // swapping a per-ABI APK for the universal one look like a downgrade.
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
            isUniversalApk = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // Room's exported schemas double as migration-test fixtures. Robolectric
    // reads the app's merged assets for local tests, so the schemas ride along
    // in the DEBUG variant's assets — the canonical Room migration-test setup —
    // and MigrationTestHelper can build a real v3 database on the JVM to prove
    // MIGRATION_3_4 against both endpoints. Release builds stay clean; no
    // user-facing build carries the schemas.
    sourceSets.getByName("debug").assets.srcDirs("$projectDir/schemas")

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
        // AGP 8 stores .so files raw so the installer can mmap straight out of the
        // APK, which is the right trade for a Play download. These builds are
        // sideloaded whole over whatever connection the user has, so compressing
        // MapLibre's and SQLCipher's native libraries — together the bulk of the
        // download — matters more than the milliseconds saved at install time.
        jniLibs.useLegacyPackaging = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true

        unitTests.all {
            // /tmp here is a tmpfs — RAM, shared with everything else on the box.
            // Robolectric unpacks a native runtime per SDK level into java.io.tmpdir,
            // which failed with "No space left on device" and spent memory the build
            // is deliberately conserving. Real disk instead.
            it.systemProperty(
                "java.io.tmpdir",
                rootProject.layout.buildDirectory.dir("test-tmp").get().asFile
                    .also { dir -> dir.mkdirs() }.absolutePath
            )
            // 2g, not the 1g the logic-only suite was happy with: the screenshot
            // tests render full Compose screens through Robolectric Native
            // Graphics, and a starved heap shows up there as an OOM inside
            // Robolectric's sandbox rather than as a readable failure.
            it.maxHeapSize = "2048m"
            // One fresh JVM per test class. Robolectric's nativeruntime loader
            // opens a ZipFS over the fonts jar and shares it across the sandbox
            // classloaders one worker JVM carries; from the second Robolectric
            // class in the same JVM the font copy either dies on
            // FileSystemAlreadyExistsException (4.14) or walks a
            // ClosedFileSystemException (4.18), and every later class boots
            // without its native runtime — UnsatisfiedLinkError on the first
            // SQLite call. The Hilt graph changed the classpath enough to make
            // that second-boot breakage deterministic on CI, not just local
            // (robolectric#10116, fixed as robolectric#11496 for the open side;
            // the closed-while-walking side is ours to dodge). A per-class JVM
            // makes every boot a first boot: 786 tests green, deterministically.
            it.setForkEvery(1)
            // One line per test as it finishes. A silent test task is the worst
            // thing to debug in CI: when a run is killed at its job timeout there
            // is no way to tell a genuinely slow suite from a worker that hung on
            // the first class. With the events logged, the job log itself shows
            // the last test that ran, which is where the next investigation
            // begins.
            it.testLogging {
                events("passed", "skipped", "failed")
            }
        }
    }

    androidResources {
        generateLocaleConfig = false
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
}

// Style gate: ktlint reads its code style and rule overrides from the committed
// .editorconfig (ktlint_code_style = android_studio), so a run in CI and a run
// anywhere else can never disagree about what "clean" means.
ktlint {
    version.set(libs.versions.ktlintCli.get())
}

// Code-smell gate. The config only turns off rules that cannot be satisfied
// here; everything else fires, and pre-existing findings live in the committed
// baseline so the gate only ever blocks NEW issues.
detekt {
    buildUponDefaultConfig = true
    config.setFrom(files("$rootDir/config/detekt/detekt.yml"))
    baseline = file("$rootDir/config/detekt/baseline.xml")
    parallel = false
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.navigation.compose)
    // The fold's posture and bounds, read from the Activity's window and fed to
    // WindowLayout's pure arithmetic as plain ints. The library runs without the
    // OEM window extensions — a device without them simply reports a window with
    // no fold — which is why every fold-aware path in the app can degrade to the
    // flat-phone layout instead of crashing.
    implementation(libs.androidx.window)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // Dependency injection (Phase 10, ADR-012). One runtime artifact plus the
    // KSP processor that generates the component; the androidx pair covers the
    // two WorkManager jobs (@HiltWorker) and the screens' hiltViewModel()
    // calls — inside a NavHost the plain androidx viewModel() never reaches
    // the Hilt factory (the NavBackStackEntry's SavedStateViewModelFactory
    // reflects on two constructor shapes the graph-built classes do not have),
    // which the emulator e2e caught as a first-screen crash.
    implementation(libs.hilt.android)
    ksp(libs.hilt.android.compiler)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)
    // Encrypts the database at rest. Consumer ProGuard rules come with the AAR, so
    // R8 keeps the native entry points without anything added here.
    implementation(libs.sqlcipher.android)

    // Loads app/src/main/baseline-prof.txt on Android < 12, where ART reads no
    // install-time profile on its own (ADR-010). Android 12+ installs it during
    // the app install itself; without this artifact the profile the benchmark
    // workflow generates would be dead weight below Android 12.
    implementation(libs.androidx.profileinstaller)

    // Home-screen widget (Phase 10). Glance composes the widget's RemoteViews,
    // so the app never hand-writes an XML RemoteViews tree; the artifact pulls
    // no Compose UI dependency with it — the widget renders in the launcher's
    // process, not the app's. Consumer ProGuard rules ship in the AAR.
    implementation(libs.androidx.glance.appwidget)

    // Deferred background work: the daily sweep that empties the recently-
    // deleted bin. Runtime KTX for the CoroutineWorker; nothing else here.
    implementation(libs.androidx.work.runtime.ktx)

    // Deferred background work: the daily sweep that empties the recently-
    // deleted bin. Runtime KTX for the CoroutineWorker; nothing else here.

    implementation(libs.androidx.datastore.preferences)
    // Back-ports the Android 12 splash screen to Android 7 (Nougat), which is
    // now the minimum.
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.exifinterface)
    // In-app patok capture (Phase 9, ADR-004). CameraX ships consumer ProGuard
    // rules in the AARs, so R8 digests it without anything added to the rules
    // file; camera-camera2 is what carries the ~2 MB the size budget accounts
    // for, and nothing beyond the four artifacts is pulled in.
    //
    // The exclusion is the one non-optional part of adopting CameraX into a
    // graph that already carries full Guava: CameraX's POMs ask for the real
    // com.google.guava:listenablefuture one-class jar, whose single class
    // (ListenableFuture) is also inside full Guava, and Gradle resolving both
    // fails :app:checkDebugDuplicateClasses. The compiler needs the interface
    // though, and the version-catalog pin below puts full Guava — which the
    // runtime graph already resolved anyway — on the compile classpath to
    // provide it. The stub jar CameraX's own POM alternative would bring has no
    // classes at all, so excluding the real jar and using Guava is the only
    // combination that both compiles and passes the duplicate check.
    implementation(libs.androidx.camera.core) {
        exclude(group = "com.google.guava", module = "listenablefuture")
    }
    implementation(libs.androidx.camera.camera2) {
        exclude(group = "com.google.guava", module = "listenablefuture")
    }
    implementation(libs.androidx.camera.lifecycle) {
        exclude(group = "com.google.guava", module = "listenablefuture")
    }
    implementation(libs.androidx.camera.view) {
        exclude(group = "com.google.guava", module = "listenablefuture")
    }
    // Full Guava for the compile classpath — CameraX's API hands back a
    // ListenableFuture (ProcessCameraProvider.getInstance), and with the real
    // one-class jar excluded above this artifact is the only place the
    // interface comes from. The version matches what the runtime graph already
    // resolved (Coil pulls Guava transitively), so this pin adds no new jar.
    implementation("com.google.guava:guava:32.0.1-jre")
    // Fingerprint or screen-lock confirmation for the app lock. Pulls in
    // androidx.fragment, which is why MainActivity is a FragmentActivity.
    implementation(libs.androidx.biometric)
    implementation(libs.coil.compose)

    // Opt-in crash reporting (ADR-011). The smallest ACRA surface that can send
    // a minimal report to a user-configured endpoint: the core engine, the HTTP
    // sender, and the toast plugin. No dialog or notification plugin — a crash
    // announces itself with one toast and nothing else. What goes into the
    // report is restricted in CrashReporting; here only the artifacts are fixed.
    implementation(libs.acra.core)
    implementation(libs.acra.http)
    implementation(libs.acra.toast)

    // The map engine. Vector tiles, a style JSON the app can generate and store
    // locally, and an offline region downloader — all without an API key and
    // without Google Play Services.
    implementation(libs.maplibre.android)

    // Boundary-agreement signature capture (Phase 10): stroke capture and
    // rasterisation from the Jetpack ink library — deliberately not a PDF
    // signing flow. Built against kotlin-stdlib 2.0.21 and minCompileSdk 35,
    // both of which this build already satisfies, so nothing else moves.
    implementation(libs.androidx.ink.authoring)
    implementation(libs.androidx.ink.rendering)
    implementation(libs.androidx.ink.strokes)
    implementation(libs.androidx.ink.brush)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.androidx.room.testing)

    // Screenshot regression (Phase 7). The captures run on the JVM through
    // Robolectric Native Graphics, so no emulator is needed and the gate can
    // sit on every relevant PR. ui-test-junit4 provides the Compose test
    // machinery; ui-test-manifest declares the ComponentActivity the capture
    // API launches (unit tests build the debug variant, so debugImplementation
    // is what puts the manifest on the merged test manifest).
    testImplementation(libs.roborazzi.core)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.espresso.core)

    // The producer half of the baseline profile wiring (Phase 8): points the
    // generateBaselineProfile task at the BaselineProfileRule generators in
    // :benchmark. How the generated profile lands in the repo is documented at
    // the top of .github/workflows/benchmark.yml.
    baselineProfile(project(":benchmark"))
}

// Robolectric fetches the android-all SDK jars at test-run time, outside the
// Gradle dependency graph, straight from Maven Central. CI runners share a
// small IP pool with the rest of the internet and Maven Central answers that
// pool with HTTP 429 often enough that a whole Robolectric suite can die on
// its first fetch (both attempts of one such run failed exactly this way).
// The fix has two halves, and neither belongs to a developer machine:
// the CI workflows cache the fetch directory between runs (so the fetch only
// happens on a cold cache), and set ROBOLECTRIC_MIRROR to a public mirror of
// Maven Central that is willing to serve the runner pool (so a cold cache is
// still survivable). Unset locally — as it is everywhere outside CI — none of
// this changes anything: no property, no mirror, same resolver as before.
tasks.withType<Test>().configureEach {
    System.getenv("ROBOLECTRIC_MIRROR")?.takeIf { it.isNotBlank() }?.let { mirror ->
        systemProperty("robolectric.dependency.repo.url", mirror)
    }
}

// Robolectric fetches the android-all SDK jars at test-run time, outside the
// Gradle dependency graph, straight from Maven Central. CI runners share a
// small IP pool with the rest of the internet and Maven Central answers that
// pool with HTTP 429 often enough that a whole Robolectric suite can die on
// its first fetch (both attempts of one such run failed exactly this way).
// The fix has two halves, and neither belongs to a developer machine:
// the CI workflows cache the fetch directory between runs (so the fetch only
// happens on a cold cache), and set ROBOLECTRIC_MIRROR to a public mirror of
// Maven Central that is willing to serve the runner pool (so a cold cache is
// still survivable). Unset locally — as it is everywhere outside CI — none of
// this changes anything: no property, no mirror, same resolver as before.
tasks.withType<Test>().configureEach {
    System.getenv("ROBOLECTRIC_MIRROR")?.takeIf { it.isNotBlank() }?.let { mirror ->
        systemProperty("robolectric.dependency.repo.url", mirror)
    }
}
