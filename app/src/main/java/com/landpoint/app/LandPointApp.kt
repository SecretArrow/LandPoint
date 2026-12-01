package com.landpoint.app

import android.app.Application
import android.os.Build
import android.util.Log
import com.landpoint.app.crash.CrashReporting
import com.landpoint.app.data.RecentlyDeletedWorker
import com.landpoint.app.map.MapLibreInit
import com.landpoint.app.map.offline.TilePrefetchWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

class LandPointApp : Application() {

    lateinit var container: AppContainer
        private set

    /**
     * Opt-in crash reporting (ADR-011). Held here rather than in the container
     * because it is process-level wiring, not something any screen or ViewModel
     * consumes: it watches the settings flow and arms ACRA only if the user's
     * switch says so and the build carries an endpoint. Constructed after the
     * container, since it reads the settings through it.
     */
    lateinit var crashReporting: CrashReporting
        private set

    /**
     * Process-lifetime scope for the prefetch-schedule watcher.
     *
     * Its own scope rather than the container's `appScope` so the watcher is
     * not entangled with the offline download queue: cancelling one should
     * never cancel the other, and the two have nothing to share.
     */
    private val prefetchScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        crashReporting = CrashReporting(this, container.settings, container.strings)

        // Before any MapView is constructed, and here rather than on a map screen
        // because it loads the native rendering library — a cost worth paying while
        // the launcher icon is still animating instead of on the first frame of a map.
        MapLibreInit.start(this)

        // The recently-deleted bin empties itself through the daily WorkManager
        // job, which is cheap to re-assert here and self-heals when the OS has
        // lost the schedule. The purge itself deliberately does NOT run inline
        // at launch: an eager database sweep on the cold-start path slows every
        // launch for a task that can always wait a day, and in the JVM test
        // environment it races the test harness's own database setup. The
        // worker is the only purge entry point; a binned parcel is invisible to
        // every live query the moment it is deleted, so a purge that waits for
        // the worker is only ever reclaiming storage, never correctness.
        runCatching { RecentlyDeletedWorker.schedule(this) }
            .onFailure { Log.w(TAG, "could not schedule the bin purge", it) }

        // The tile-prefetch job is opt-in, so unlike the bin purge it is only
        // scheduled while the user's switch says so. A collector on the
        // settings flow re-asserts the schedule on every change: on schedules
        // the periodic work, off cancels it, and the gate inside the worker is
        // the backstop for a run the OS launches between a flip-off and the
        // cancellation landing. Held on a process scope so the watcher outlives
        // any one screen — the toggle is in Settings, but the schedule it owns
        // has to keep matching the switch while the user is anywhere else.
        //
        // The watcher is skipped in the JVM (Robolectric) test environment, and
        // twice over: a process-lifetime coroutine is the one thing a Robolectric
        // sandbox cannot host. Every test tears its application down, but a
        // coroutine on Dispatchers.Default survives the sandbox — and so the
        // first settings read lands, uncaught and unsandboxed, somewhere in a
        // later test, WorkManager by then torn down behind it, Dispatchers.Main
        // being set or reset by whichever test owns the thread now. That is not
        // a race the schedule can be made robust against; it is an environment
        // the watcher was never meant to run in. The schedule calls themselves
        // stay guarded per emission anyway: an emission arriving after the OS
        // has dropped WorkManager's state (a cleared app, an exotic OEM) must
        // cost the toggle nothing more than a log line.
        // A real device's fingerprint never mentions robolectric; the JVM
        // environment's is literally the string below.
        val onJvmTestSandbox = Build.FINGERPRINT?.contains("robolectric", ignoreCase = true) == true
        if (!onJvmTestSandbox) {
            runCatching {
                prefetchScope.launch {
                    runCatching {
                        container.settings.autoPrefetchTiles.distinctUntilChanged().collect { on ->
                            runCatching {
                                if (on) {
                                    TilePrefetchWorker.scheduleIfNeeded(this@LandPointApp)
                                } else {
                                    TilePrefetchWorker.cancel(this@LandPointApp)
                                }
                            }.onFailure { Log.w(TAG, "could not update the prefetch schedule", it) }
                        }
                    }.onFailure { Log.w(TAG, "the prefetch watcher stopped", it) }
                }
            }.onFailure { Log.w(TAG, "could not start the prefetch watcher", it) }
        }

        // Last, so the gate's first DataStore read happens against a fully built
        // container. It arms nothing unless the switch is on and the build has an
        // endpoint; on the default install both answers are "no" and ACRA's code
        // is never reached.
        crashReporting.start()
    }

    private companion object {
        const val TAG = "LandPointApp"
    }
}
