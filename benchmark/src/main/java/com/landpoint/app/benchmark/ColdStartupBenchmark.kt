package com.landpoint.app.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Cold-start measurement for the budget in ADR-010 (p95 <= 800 ms).
 *
 * `COLD` is the honest scenario for LandPoint's users: the app is sideloaded,
 * opened once from a file manager, and every launch after the process has been
 * killed is a cold start — there is no long-lived process to keep warm.
 *
 * `CompilationMode.None()` measures the ART state a fresh install actually gets
 * rather than forcing a compilation pass first, so the numbers include exactly
 * the JIT cost the baseline profile (app/src/main/baseline-prof.txt, generated
 * by [BaselineProfileGenerator]) exists to remove. Re-measuring after that
 * profile lands is the follow-up that proves the improvement.
 *
 * [FrameTimingMetric] rides along because the first frames a cold start renders
 * are the slowest ones the user sees; dropping them from the startup story
 * would hide the jankiest frames in the app behind a startup-only number.
 */
@RunWith(AndroidJUnit4::class)
class ColdStartupBenchmark {

    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun coldStartup() = benchmarkRule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = listOf(StartupTimingMetric(), FrameTimingMetric()),
        compilationMode = CompilationMode.None(),
        startupMode = StartupMode.COLD,
        // Five iterations is the floor for a percentile gate: ADR-010 reads the
        // p95, and fewer samples than this has no tail to read — the number
        // would just be the median wearing a different name.
        iterations = 5,
        setupBlock = {
            // With COLD the framework kills the process between iterations
            // itself; the setup block only has to guarantee the launcher is in
            // front so the next start really is a start from nothing.
            pressHome()
        }
    ) {
        startActivityAndWait()
    }
}
