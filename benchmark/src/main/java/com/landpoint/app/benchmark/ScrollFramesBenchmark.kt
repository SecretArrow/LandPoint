package com.landpoint.app.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Scroll-frame measurement for the budget in ADR-010 (p90 frame <= 16 ms).
 *
 * `WARM` start, not `COLD`: what the gate wants is the steady-state frame cost
 * of the parcel list while it moves — the state a user is in for the whole time
 * they spend picking one parcel out of many. The cold-start cost of getting
 * there belongs to [ColdStartupBenchmark].
 */
@RunWith(AndroidJUnit4::class)
class ScrollFramesBenchmark {

    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun scrollParcelList() = benchmarkRule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = CompilationMode.None(),
        startupMode = StartupMode.WARM,
        // Ten iterations, one full swipe each: a single 300 ms gesture already
        // crosses the ten-frame minimum the gate needs, and ten of them give
        // FrameTimingMetric enough samples for its percentile report to mean
        // something on a shared runner.
        iterations = 10,
        setupBlock = {
            pressHome()
            startActivityAndWait()
            dismissIntroductionIfShown()
        }
    ) {
        swipeDownList()
    }

    /**
     * Skips the first-run introduction when it is up, so a fresh-install run
     * measures the list and not the onboarding pager. The Skip button lives
     * only on the introduction, so the wait returns quickly on every later
     * iteration.
     */
    private fun MacrobenchmarkScope.dismissIntroductionIfShown() {
        device.findObject(By.text("Skip"))?.click()
        // Wait out the page change, or the first scroll gesture lands on the
        // introduction mid-transition instead of the list.
        device.wait(Until.hasObject(By.pkg(TARGET_PACKAGE).depth(0)), INTRO_SETTLE_MS)
    }

    /**
     * One bottom-to-top swipe across the middle of the screen.
     *
     * The gesture targets screen centre rather than a resolved list node on
     * purpose: Compose only exposes resource ids to UiAutomator with
     * `testTagsAsResourceId` enabled, which the app does not turn on, so there
     * is no stable node to grab. On a fresh install the list is short and the
     * swipe may not travel — the frames it drives are still real frames, but
     * runs that want genuinely loaded scroll data should seed parcels first
     * (the Maestro flow 01 shows the UI path).
     */
    private fun MacrobenchmarkScope.swipeDownList() {
        val centerX = device.displayWidth / 2
        val startY = (device.displayHeight * SWIPE_START_FRACTION).toInt()
        val endY = (device.displayHeight * SWIPE_END_FRACTION).toInt()
        device.swipe(centerX, startY, centerX, endY, SWIPE_STEPS)
    }

    private companion object {
        /** Swipes start low on the screen and end high, the natural reading direction. */
        const val SWIPE_START_FRACTION = 0.7f
        const val SWIPE_END_FRACTION = 0.3f

        // UiAutomator measures a gesture in steps, not milliseconds; 300 steps
        // is a slow, smooth fling that renders dozens of frames per iteration,
        // which is exactly what the gate is here to sample.
        const val SWIPE_STEPS = 300

        /** One glance at whether the introduction changed pages is enough. */
        const val INTRO_SETTLE_MS = 5_000L
    }
}
