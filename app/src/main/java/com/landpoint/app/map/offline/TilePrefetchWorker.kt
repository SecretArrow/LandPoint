package com.landpoint.app.map.offline

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.landpoint.app.data.LandRepository
import com.landpoint.app.data.SettingsRepository
import com.landpoint.app.map.GeoBounds
import com.landpoint.app.map.MapProvider
import com.landpoint.app.map.MapProviders
import com.landpoint.app.util.GeoPoint
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first

private const val TAG = "TilePrefetchWorker"

/**
 * The shallowest zoom the prefetch asks for.
 *
 * Below this the tiles are shared by every download anyway (a whole country at
 * zoom 6 is a handful of tiles), and fetching them per-prefetch is work for no
 * coverage the user would notice. Matches the offline-maps screen's floor so a
 * prefetch and a manual download cover the same zoom span.
 */
private const val PREFETCH_MIN_ZOOM = 12

/**
 * The deepest zoom the prefetch asks for.
 *
 * Past 17 the street tiles are being redrawn from geometry the phone already
 * has, so another level doubles the download for no extra detail — the same
 * reasoning as the offline-maps screen's ceiling. Kept here rather than
 * imported because that screen's constant is file-private, and duplicating the
 * figure with its own explanation is clearer than reaching across a package for
 * a number that is allowed to drift independently.
 */
private const val PREFETCH_MAX_ZOOM = 17

/**
 * Prefetches offline map tiles for every stored parcel polygon, behind a
 * WiFi-and-battery gate.
 *
 * One job with two entry points. The periodic schedule
 * ([scheduleIfNeeded]/[cancel]) runs at most every twelve hours and only when
 * the OS itself reports the device is on an unmetered network, which is the
 * cheapest possible pre-filter: a worker that never starts costs nothing. The
 * manual entry point ([runNow]) is the "Refresh offline tiles now" action in
 * Settings, which bypasses nothing — the same WiFi and battery gate applies —
 * but does not wait for the next twelve-hour window.
 *
 * The actual fetching is delegated to [OfflineDownloadCoordinator.start], the
 * same path the offline-maps screen uses, so the budget limits, the queue and
 * the tile ceiling all apply unchanged. Building a second tile stack here would
 * duplicate every one of those guarantees and is explicitly out of scope.
 *
 * What is new here is the gate (see [TilePrefetchPlan] and [PrefetchConditions])
 * and the centroid math: every stored parcel polygon's centroid becomes a 500 m
 * box, the boxes are merged into one, and that one box is what the coordinator
 * is asked to download.
 *
 * [HiltWorker] (Phase 10, ADR-012) resolves the collaborators below from the
 * graph, via the factory the Application's WorkManager
 * [androidx.work.Configuration] supplies — the same graph every ViewModel reads.
 */
@HiltWorker
class TilePrefetchWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val settings: SettingsRepository,
    private val repository: LandRepository,
    private val archiveStore: ArchiveStore,
    private val downloads: OfflineDownloadCoordinator
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        // The toggle is re-read on every run rather than trusted from when the
        // schedule was made: a user who flipped the switch off expects the next
        // periodic tick to do nothing, and a manual run from Settings carries
        // the toggle's current value rather than the value it had when the row
        // was wired up.
        val enabled = settings.autoPrefetchTiles.first()
        if (!enabled) {
            Log.i(TAG, "auto-prefetch is off; skipping")
            return Result.success()
        }

        val threshold = settings.prefetchBatteryThreshold.first()
        val conditions = PrefetchConditionsReader(applicationContext).read(threshold)
        if (conditions == null) {
            Log.i(TAG, "could not read connectivity or battery; retrying later")
            return Result.retry()
        }
        if (!conditions.allows()) {
            Log.i(
                TAG,
                "gate not satisfied (wifi=${conditions.onUnmeteredWifi}, " +
                    "battery=${conditions.batteryPercent}% < ${conditions.batteryThresholdPercent}%); skipping"
            )
            return Result.success()
        }

        val centroids = repository.polygonCentroids()
        val box = TilePrefetchPlan.mergedBox(centroids)
        if (box == null) {
            Log.i(TAG, "no parcel polygons to prefetch")
            return Result.success()
        }

        val provider = resolvedProvider()
        if (provider == null || !provider.allowsOfflineDownload) {
            // The current basemap does not permit storing its tiles (e.g. the
            // imported archive, or a source whose licence forbids it). Not a
            // failure: nothing went wrong, there is simply nothing this feature
            // is allowed to do for the chosen map until the user picks a
            // downloadable one.
            Log.i(TAG, "current basemap does not allow offline download; skipping")
            return Result.success()
        }

        return runCatching { prefetch(provider, box) }
            .mapCatching { result ->
                Log.i(TAG, "prefetch result: $result")
                Result.success()
            }
            .getOrElse { e ->
                Log.w(TAG, "prefetch failed", e)
                // A locked database or a transient MapLibre fault: back off and
                // try again on the next window, the same deal the bin-purge
                // worker offers.
                Result.retry()
            }
    }

    /**
     * Asks the coordinator to start the download, swallowing a refusal.
     *
     * A refusal (area too large, too many tiles, not enough space) is a
     * success from the worker's point of view: the gate did its job and the
     * budget did its job, and re-running the worker an hour later will only
     * reproduce the same refusal. The coordinator's own logs carry the reason.
     */
    private suspend fun prefetch(provider: MapProvider, box: GeoBounds): StartResult {
        val name = PREFETCH_REGION_NAME
        return downloads.start(
            provider = provider,
            name = name,
            bounds = box,
            minZoom = PREFETCH_MIN_ZOOM,
            maxZoom = PREFETCH_MAX_ZOOM
        )
    }

    /**
     * The map provider to prefetch tiles for, resolved the same way the map
     * screens resolve it: the user's chosen basemap against the imported
     * archive, if any.
     *
     * Falls back to the street tiles when nothing is chosen, because the
     * street source is the one the offline downloader was built for and the one
     * whose licence permits storage — so a user who has never picked a basemap
     * still gets a useful prefetch rather than a no-op.
     */
    private suspend fun resolvedProvider(): MapProvider? {
        val chosen = settings.basemap.first()
        val archiveName = settings.offlineMap.first()
        val archive = archiveName?.let { archiveStore.spec(it) }
        return MapProviders.resolved(chosen, archive).takeIf { it.allowsOfflineDownload }
    }

    companion object {

        /** Unique name of the periodic prefetch, so re-scheduling never duplicates it. */
        const val WORK_NAME_PERIODIC = "tile-prefetch-periodic"

        /** Unique name of the manual one-shot prefetch. */
        const val WORK_NAME_MANUAL = "tile-prefetch-manual"

        /**
         * How often the periodic job runs.
         *
         * Twelve hours rather than the WorkManager minimum of fifteen minutes
         * because a parcel boundary barely moves: the tiles around it are
         * useful for weeks, and re-fetching them twice a day is data for no
         * gain. The OS may delay the run further under its own batching, which
         * is fine — freshness here is "before the next field trip", not
         * "before the next hour".
         */
        const val REPEAT_INTERVAL_HOURS = 12L

        /**
         * Name written into the offline region's metadata, so a prefetch region
         * is recognisable in the saved-areas list and a user who does not want
         * it can delete it like any other.
         */
        const val PREFETCH_REGION_NAME = "Auto-prefetch (Wi-Fi)"

        /**
         * Makes sure the periodic prefetch is scheduled, keeping any existing
         * schedule rather than restarting its window.
         *
         * The constraints repeat the gate the worker checks itself, because the
         * OS-level constraint is the cheaper of the two: a worker the scheduler
         * never launches costs nothing, while one that launches and then bails
         * out in [doWork] has already paid for a process start. `UNMETERED`
         * covers the WiFi half; the battery half is checked in code because
         * WorkManager's `setRequiresBatteryNotLow` is a system-defined floor we
         * do not control, and the user's threshold is configurable.
         */
        fun scheduleIfNeeded(context: Context) {
            val request = PeriodicWorkRequestBuilder<TilePrefetchWorker>(
                REPEAT_INTERVAL_HOURS,
                TimeUnit.HOURS
            )
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.UNMETERED)
                        .setRequiresBatteryNotLow(true)
                        .build()
                )
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(
                    WORK_NAME_PERIODIC,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request
                )
        }

        /**
         * Removes the periodic schedule, called when the toggle is switched off.
         *
         * A running worker is not cancelled by this — WorkManager guarantees
         * only that no further periodic runs are scheduled — which is the right
         * behaviour: a download already in flight is better left to finish than
         * torn down, and the gate is re-checked at the top of the next run
         * anyway.
         */
        fun cancel(context: Context) {
            WorkManager.getInstance(context.applicationContext)
                .cancelUniqueWork(WORK_NAME_PERIODIC)
        }

        /**
         * Runs the prefetch once, now, as the Settings "Refresh offline tiles
         * now" action.
         *
         * `KEEP` so a second tap while the first is still queued does not start
         * a duplicate download: the coordinator serialises downloads anyway,
         * but skipping the enqueue spares a process start and a database read.
         * The toggle is re-checked inside [doWork], so this is safe to offer
         * even when auto-prefetch is off — a manual refresh is exactly the use
         * case for someone who wants the tiles without the background job.
         */
        fun runNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<TilePrefetchWorker>().build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(WORK_NAME_MANUAL, ExistingWorkPolicy.KEEP, request)
        }
    }
}

/**
 * Centroids of every stored parcel polygon, as plain [GeoPoint]s.
 *
 * Lives on the repository as an extension rather than a member so the worker
 * reaches it through the same `polygonOutlines` path the boundary-overlap check
 * uses, without the repository growing a prefetch-specific method. A polygon
 * with fewer than three corners has no area and no centroid worth prefetching,
 * so it is dropped here the same way [LandRepository.polygonOutlines] drops it.
 */
suspend fun com.landpoint.app.data.LandRepository.polygonCentroids(): List<GeoPoint> = polygonOutlines().mapNotNull { outline ->
    val corners = outline.corners
    if (corners.size < 3) return@mapNotNull null
    // The arithmetic mean of the corners, not the area-weighted centroid: a
    // 500 m box around either covers the whole parcel either way, and the
    // mean is one pass over the ring with no trigonometry.
    val lat = corners.sumOf { it.latitude } / corners.size
    val lon = corners.sumOf { it.longitude } / corners.size
    GeoPoint(lat, lon)
}
