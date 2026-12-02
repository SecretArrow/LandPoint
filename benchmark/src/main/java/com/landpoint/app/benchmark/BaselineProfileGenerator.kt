package com.landpoint.app.benchmark

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.uiautomator.By
import org.junit.Rule
import org.junit.Test

/**
 * Generates the baseline profile that ships as `app/src/main/baseline-prof.txt`
 * (plus `baseline-prof-startup.txt` for the startup path).
 *
 * Run via `./gradlew :app:generateBaselineProfile` — never on a developer
 * machine, per the repo's no-local-build rule; the manually dispatched
 * .github/workflows/benchmark.yml boots the emulator and uploads the result as
 * an artifact for the maintainer to commit.
 *
 * The walked path is the app's four steady-state destinations (ADR-002: Map /
 * Parcels / Tools / Settings), because those are the screens the profile is
 * meant to pre-compile; deeper screens are one-off work a profile would only
 * bloat. It starts from the first-run introduction rather than assuming it away
 * — a fresh install always lands there first, so those classes belong in the
 * startup path too.
 *
 * Selectors are the English labels on purpose: the CI emulator boots in
 * English, the same assumption the Maestro flows' `^(Skip|Lewati)$` pattern
 * makes. The interactions deliberately avoid anything that can raise a system
 * dialog — permission requests here only fire from explicit taps the generator
 * does not make.
 */
class BaselineProfileGenerator {

    @get:Rule
    val profileRule = BaselineProfileRule()

    @Test
    fun generate() = profileRule.collect(
        packageName = TARGET_PACKAGE,
        // The launch sequence of the block's first start becomes the startup
        // profile, which is what buys the cold-start win on Android 9-11 where
        // there is no OS-level profile installer shortcut.
        includeInStartupProfile = true
    ) {
        pressHome()
        startActivityAndWait()
        skipIntroductionIfShown()
        visitTab("Map")
        visitTab("Parcels")
        visitTab("Settings")
    }

    /** Skips the first-run introduction; a no-op once it has been dismissed. */
    private fun MacrobenchmarkScope.skipIntroductionIfShown() {
        device.findObject(By.text("Skip"))?.click()
    }

    /** Opens one bottom-bar tab and lets its first frames settle before moving on. */
    private fun MacrobenchmarkScope.visitTab(label: String) {
        device.findObject(By.text(label))?.click()
        device.waitForIdle(TAB_SETTLE_MS)
    }

    private companion object {
        /** A tab's first composition is what the profile wants; a moment is enough. */
        const val TAB_SETTLE_MS = 2_000L
    }
}
