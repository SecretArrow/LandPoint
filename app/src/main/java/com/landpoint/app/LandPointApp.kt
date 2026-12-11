package com.landpoint.app

import android.app.Application
import android.os.Build
import android.util.Log
import androidx.glance.appwidget.updateAll
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.landpoint.app.crash.CrashReporting
import com.landpoint.app.data.RecentlyDeletedWorker
import com.landpoint.app.data.SettingsRepository
import com.landpoint.app.map.MapLibreInit
import com.landpoint.app.map.offline.TilePrefetchWorker
import com.landpoint.app.widget.LandPointWidget
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * The application class, and since Phase 10 (ADR-012) the root of the Hilt
 * component tree: [HiltAndroidApp] builds the graph the hand-rolled
 * `AppContainer` used to build, and member injection below puts the
 * process-level wiring on this class where the container used to expose it.
 *
 * What the migration deliberately did NOT move: the launch order. Every step
 * below runs exactly when it ran before, in exactly the same order, and the
 * settings the prefetch watcher reads come from the same DataStore the rest of
 * the app reads — only the way those objects are reached has changed.
 */
@HiltAndroidApp
class LandPointApp :
    Application(),
    Configuration.Provider {

    /**
     * Opt-in crash reporting (ADR-011). Held here rather than in the graph's
     * depths because it is process-level wiring, not something any screen or
     * ViewModel consumes: it watches the settings flow and arms ACRA only if
     * the user's switch says so and the build carries an endpoint. Injected
     * before [onCreate] runs, so its first DataStore read still happens against
     * a fully built graph.
     */
    @Inject
    lateinit var crashReporting: CrashReporting

    /**
     * The settings repository, for the prefetch-schedule watcher below. The
     * rest of the app reaches Settings through its own injection points; only
     * the watcher needs it at process scope.
     */
    @Inject
    lateinit var settings: SettingsRepository

    /**
     * Serves the two WorkManager jobs ([RecentlyDeletedWorker],
     * [TilePrefetchWorker]) their dependencies from the graph, via the
     * [Configuration] below. The library's default initializer is removed from
     * the manifest so this is the one configuration WorkManager ever runs with.
     */
    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    /**
     * Process-lifetime scope for the prefetch-schedule watcher.
     *
     * Its own scope rather than the graph's application scope so the watcher is
     * not entangled with the offline download queue: cancelling one should
     * never cancel the other, and the two have nothing to share.
     */
    private val prefetchScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()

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

        // A real device's fingerprint never mentions robolectric; the JVM
        // environment's is literally the string below. The two process-lifetime
        // coroutines further down — the widget refresh and the prefetch
        // watcher — are both skipped behind it.
        val onJvmTestSandbox = Build.FINGERPRINT?.contains("robolectric", ignoreCase = true) == true

        // The home-screen widget (Phase 10) gets one refresh per launch: the
        // system's own updatePeriodMillis covers the stretches between launches,
        // and this covers the launch that follows a change the widget has not
        // seen yet. Same guard as the prefetch watcher — a process-lifetime
        // coroutine is the one thing a Robolectric sandbox cannot host — and
        // the same runCatching posture: a widget that fails to refresh must
        // never cost a launch anything more than a log line. The update runs
        // only where a widget is actually bound; with none on any home screen
        // it resolves to no work at all.
        if (!onJvmTestSandbox) {
            prefetchScope.launch {
                runCatching { LandPointWidget().updateAll(this@LandPointApp) }
                    .onFailure { Log.w(TAG, "could not refresh the home-screen widget", it) }
            }
        }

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
        // cost the toggle nothing more than a log line. The sandbox guard it
        // shares with the widget refresh is declared above, beside that block.
        if (!onJvmTestSandbox) {
            runCatching {
                prefetchScope.launch {
                    runCatching {
                        settings.autoPrefetchTiles.distinctUntilChanged().collect { on ->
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
        // graph. It arms nothing unless the switch is on and the build has an
        // endpoint; on the default install both answers are "no" and ACRA's code
        // is never reached.
        crashReporting.start()
    }

    /**
     * WorkManager's configuration: the factory that resolves the two workers'
     * dependencies, and nothing else — the defaults the library chooses for
     * executors and logging are the ones it chose before the migration too.
     */
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    private companion object {
        const val TAG = "LandPointApp"
    }
}
