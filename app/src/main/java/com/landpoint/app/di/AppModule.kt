package com.landpoint.app.di

import android.content.Context
import android.content.res.AssetManager
import com.landpoint.app.PendingDeletes
import com.landpoint.app.data.AgreementStore
import com.landpoint.app.data.LandRepository
import com.landpoint.app.data.PhotoStamper
import com.landpoint.app.data.PhotoStore
import com.landpoint.app.data.SettingsRepository
import com.landpoint.app.data.db.DatabaseCipher
import com.landpoint.app.data.db.DatabaseStorage
import com.landpoint.app.data.export.BackupManager
import com.landpoint.app.data.export.ImportExportManager
import com.landpoint.app.data.export.PdfExporter
import com.landpoint.app.location.DeviceSensors
import com.landpoint.app.location.GnssSignal
import com.landpoint.app.location.LocationData
import com.landpoint.app.location.LocationProvider
import com.landpoint.app.location.LocationTracker
import com.landpoint.app.location.ServiceWalkRecorder
import com.landpoint.app.location.WalkRecorder
import com.landpoint.app.map.MapStyleFactory
import com.landpoint.app.map.offline.ArchiveStore
import com.landpoint.app.map.offline.OfflineDownloadCoordinator
import com.landpoint.app.map.offline.OfflineRegionStore
import com.landpoint.app.map.offline.OfflineStyleWriter
import com.landpoint.app.ui.agreement.SketchSaver
import com.landpoint.app.ui.capture.CameraXController
import com.landpoint.app.ui.capture.CaptureCamera
import com.landpoint.app.util.AppStrings
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map

/**
 * The one process-wide scope the graph carries (Phase 10, ADR-012).
 *
 * Only the offline download queue consumes it, and it needs exactly this: a
 * download has to keep running — and the next one in the queue has to start —
 * while the user is somewhere else in the app or has put the phone in their
 * pocket. A `viewModelScope` would cancel that the moment the offline screen
 * closed. `SupervisorJob` so one failed download cannot take the queue down
 * with it. Marked with its own qualifier because nothing here should ever
 * mistake it for an unbounded general-purpose scope.
 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope

/**
 * The live position feed, in the exact shape the patok capture screen's
 * ViewModel has always taken it (Phase 9, ADR-004).
 *
 * `Flow<LocationData>` and `Flow<Boolean>` are not names Hilt can tell apart on
 * its own, so the capture ViewModel's two stream-shaped constructor parameters
 * are qualified: this one carries the fixes, [CoordFormatDms] the reduced
 * coordinate-format setting. The qualifier changes nothing for a plain
 * construction — the JVM unit tests still build the ViewModel from hand-made
 * flows exactly as before.
 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class LocationFixes

/**
 * The coordinate-format setting, already reduced to "DMS?", for the patok
 * capture screen's ViewModel. See [LocationFixes] for why a qualifier exists.
 */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class CoordFormatDms

/**
 * The application graph (Phase 10, ADR-012), in the same shape and with the
 * same construction parameters `AppContainer` carried.
 *
 * Every provider below is the line the old container had in a `by lazy`
 * property, with the laziness Hilt supplies itself: nothing is constructed
 * until something first asks, and `@Singleton` keeps the one-instance-per-
 * process property the container gave them. The classes themselves stay
 * annotation-free — they are constructed here exactly as the tests construct
 * them, so a provider change never reaches a test or a constructor.
 */
@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun assets(@ApplicationContext context: Context): AssetManager = context.assets

    /**
     * A scope that lives as long as the process, for work no screen owns.
     *
     * Only the offline download queue uses it — see [ApplicationScope].
     */
    @Provides
    @Singleton
    @ApplicationScope
    fun appScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Localised strings, read against the app's resources and language setting. */
    @Provides
    @Singleton
    fun strings(@ApplicationContext context: Context): AppStrings = AppStrings(context)

    /** Where photos and camera captures are stored. */
    @Provides
    @Singleton
    fun photoStore(@ApplicationContext context: Context): PhotoStore = PhotoStore(context)

    /**
     * The boundary-agreement signature sheets (Phase 10): rasterises captured
     * ink strokes into the PNG attached to the parcel alongside its photos.
     * Held beside [photoStore] because it writes to the same app-private
     * images directory, and through the repository's photo rows the sketches
     * ride every backup, restore and purge exactly as photos do.
     */
    @Provides
    @Singleton
    fun agreementStore(@ApplicationContext context: Context): AgreementStore = AgreementStore(context)

    /** The saver the sketch machine drives: a one-line bridge to the store. */
    @Provides
    @Singleton
    fun sketchSaver(store: AgreementStore): SketchSaver = SketchSaver { landId, strokes ->
        store.persist(landId, strokes.mapNotNull { it.stroke })
    }

    @Provides
    @Singleton
    fun photoStamper(@ApplicationContext context: Context, strings: AppStrings): PhotoStamper = PhotoStamper(context, strings)

    /**
     * The in-app viewfinder's CameraX controller (Phase 9, ADR-004). Shared
     * rather than per-ViewModel for the same reason [locationTracker] is: only
     * one capture screen can be open at a time, and the controller holds no
     * state between binds beyond what the last one left in it.
     */
    @Provides
    @Singleton
    fun captureCamera(@ApplicationContext context: Context): CaptureCamera = CameraXController(context)

    /** Maps the user imported themselves. */
    @Provides
    @Singleton
    fun archiveStore(@ApplicationContext context: Context): ArchiveStore = ArchiveStore(context)

    /** Turns a chosen style into the JSON document MapLibre draws from. */
    @Provides
    @Singleton
    fun mapStyleFactory(assets: AssetManager): MapStyleFactory = MapStyleFactory(assets)

    @Provides
    @Singleton
    fun offlineRegions(@ApplicationContext context: Context): OfflineRegionStore = OfflineRegionStore(context)

    @Provides
    @Singleton
    fun offlineStyles(@ApplicationContext context: Context, assets: AssetManager): OfflineStyleWriter = OfflineStyleWriter(context, assets)

    /**
     * Shared, like [pendingDeletes] and for the same reason: a download outlives the
     * screen it was started from, and two coordinators would mean two queues each
     * believing it was the only one running.
     */
    @Provides
    @Singleton
    fun offlineDownloads(
        @ApplicationContext context: Context,
        regions: OfflineRegionStore,
        styles: OfflineStyleWriter,
        @ApplicationScope scope: CoroutineScope
    ): OfflineDownloadCoordinator = OfflineDownloadCoordinator(
        context = context,
        regions = regions,
        styles = styles,
        scope = scope
    )

    @Provides
    @Singleton
    fun settings(@ApplicationContext context: Context): SettingsRepository = SettingsRepository(context)

    @Provides
    @Singleton
    fun locationProvider(@ApplicationContext context: Context): LocationProvider = LocationProvider(context)

    /**
     * The joined live reading: fix, satellites, motion, compass.
     *
     * Shared rather than built per ViewModel because the sources underneath are
     * device-wide. Two trackers would mean two `GnssStatus` callbacks and two sets of
     * sensor listeners for one phone, which costs battery and gives two screens
     * slightly different answers to the same question.
     *
     * Holding it here starts nothing: `observe()` is cold, so the radios wake only
     * while a screen is collecting.
     */
    @Provides
    @Singleton
    fun locationTracker(provider: LocationProvider, @ApplicationContext context: Context): LocationTracker = LocationTracker(
        provider = provider,
        gnss = GnssSignal(context),
        sensors = DeviceSensors(context)
    )

    /**
     * How a boundary walk is started and stopped.
     *
     * Held in the graph so the editor's ViewModel never sees a Context: the walk runs
     * in a foreground service, and starting one is the only part of recording that
     * needs the application object.
     */
    @Provides
    @Singleton
    fun walkRecorder(@ApplicationContext context: Context): WalkRecorder = ServiceWalkRecorder(context)

    @Provides
    @Singleton
    fun importExport(@ApplicationContext context: Context, repository: LandRepository): ImportExportManager =
        ImportExportManager(context, repository)

    @Provides
    @Singleton
    fun backupManager(
        @ApplicationContext context: Context,
        repository: LandRepository,
        photoStore: PhotoStore,
        importExport: ImportExportManager
    ): BackupManager = BackupManager(context, repository, photoStore, importExport)

    @Provides
    @Singleton
    fun pdfExporter(@ApplicationContext context: Context, strings: AppStrings): PdfExporter = PdfExporter(context, strings)

    /**
     * Shared, not per-ViewModel: a land deleted from its detail screen has to
     * stay undoable after that screen — and its ViewModel — is gone.
     */
    @Provides
    @Singleton
    fun pendingDeletes(repository: LandRepository): PendingDeletes = PendingDeletes(repository)

    /**
     * Whether the records on this phone are actually encrypted, reported by the
     * cipher layer once the database has had its first query. Observable rather
     * than settled by design — the migration's success is only known at the
     * first read, and Settings corrects itself if the answer turns out to be no.
     */
    @Provides
    @Singleton
    fun databaseStorage(): StateFlow<DatabaseStorage> = DatabaseCipher.storage

    /** The live position feed for the capture screen. See [LocationFixes]. */
    @Provides
    @Singleton
    @LocationFixes
    fun captureFixes(provider: LocationProvider): Flow<LocationData> = provider.observeLocation()

    /** The capture screen's coordinate-format stream. See [CoordFormatDms]. */
    @Provides
    @Singleton
    @CoordFormatDms
    fun captureCoordFormatDms(settings: SettingsRepository): Flow<Boolean> =
        settings.coordFormat.map { it == SettingsRepository.CoordFormat.DMS }
}
