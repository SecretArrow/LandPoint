package com.landpoint.app.ui.screenshot

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.landpoint.app.PendingDeletes
import com.landpoint.app.data.LandRepository
import com.landpoint.app.data.PhotoStore
import com.landpoint.app.data.SettingsRepository
import com.landpoint.app.data.db.DatabaseCipher
import com.landpoint.app.data.db.LandDatabase
import com.landpoint.app.data.export.BackupManager
import com.landpoint.app.data.export.ImportExportManager
import com.landpoint.app.data.export.PdfExporter
import com.landpoint.app.data.model.GeometryCodec
import com.landpoint.app.data.model.GeometryType
import com.landpoint.app.data.model.Land
import com.landpoint.app.data.model.toEntity
import com.landpoint.app.map.offline.ArchiveStore
import com.landpoint.app.map.offline.OfflineDownloadCoordinator
import com.landpoint.app.map.offline.OfflineRegionStore
import com.landpoint.app.map.offline.OfflineStyleWriter
import com.landpoint.app.ui.settings.SettingsScreen
import com.landpoint.app.ui.settings.SettingsViewModel
import com.landpoint.app.ui.theme.LandPointTheme
import com.landpoint.app.util.AppStrings
import com.landpoint.app.util.GeoPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Settings tab — every preference, storage report and backup action on one
 * screen — captured through the real ViewModel instead of hand-built state,
 * which is the other half of what the first gate cut deferred: Settings reads
 * DataStore, the repository count, the bin count and the offline-map stores all
 * at once, so the screen only settles once the whole graph has answered.
 *
 * The seed is a small account — three stored parcels, one already soft-deleted
 * into the recently-deleted bin — so the ViewModel's counts settle on real
 * numbers before the first frame instead of racing the async flows. The
 * viewport shows the screen's top: language, appearance, coordinate format and
 * units, each at its factory-default value, gated as rendered.
 *
 * What a JVM test host can offer is reported honestly, not faked: the storage
 * row says "not encrypted" because the SQLCipher native library does not load
 * on the JVM, and the offline stores report empty — MapLibre's region list is
 * gated on its native renderer, and the archive directory starts empty.
 *
 * The counts arrive from Room and DataStore on background threads, so like the
 * Parcels list capture, the test waits for the settled state before composing
 * (see [awaitSettledCounts]).
 *
 * The repository reads the same in-memory Room database the ViewModel tests
 * build, for one deliberate reason: the app's own database is a process
 * -wide singleton, and Robolectric reuses its classloader across the tests of a
 * run — rows seeded by an earlier class would still be in it. An in-memory
 * instance is fresh for every capture, so the counts depend on this test's seed
 * and nothing else; everything around it is the real wiring, constructed the
 * way the graph constructs it, untouched.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsScreenshotTest {

    private lateinit var context: Context
    private lateinit var db: LandDatabase
    private lateinit var repository: LandRepository
    private lateinit var viewModel: SettingsViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LandDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = LandRepository(db.landDao(), PhotoStore(context))
        // The same wiring the screen's own ViewModel resolves from the graph,
        // with the repository and its dependents (import/export, backup, pdf,
        // pending deletes) pointed at the per-test database above. The storage
        // flow stays the process singleton because whether the records are
        // encrypted is a property of the database file, not of the screen.
        val strings = AppStrings(context)
        val importExport = ImportExportManager(context, repository)
        val downloads = OfflineDownloadCoordinator(
            context = context,
            regions = OfflineRegionStore(context),
            styles = OfflineStyleWriter(context, context.assets),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        )
        viewModel = SettingsViewModel(
            settings = SettingsRepository(context),
            repository = repository,
            storage = DatabaseCipher.storage,
            importExport = importExport,
            backupManager = BackupManager(context, repository, PhotoStore(context), importExport),
            pdfExporter = PdfExporter(context, strings),
            archiveStore = ArchiveStore(context),
            downloads = downloads,
            strings = strings,
            pendingDeletes = PendingDeletes(repository),
            appContext = context
        )
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    @Test
    @Config(sdk = [34], qualifiers = SCREENSHOT_QUALIFIERS)
    fun settingsLightEnglish() {
        capture("settings_light_en.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "in-$SCREENSHOT_QUALIFIERS")
    fun settingsLightIndonesian() {
        capture("settings_light_in.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "$SCREENSHOT_QUALIFIERS-night")
    fun settingsDarkEnglish() {
        capture("settings_dark_en.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "in-$SCREENSHOT_QUALIFIERS-night")
    fun settingsDarkIndonesian() {
        capture("settings_dark_in.png")
    }

    private fun capture(fileName: String) {
        settleAnimations()
        seedParcels()
        awaitSettledCounts()
        captureRoboImage("$SCREENSHOT_DIR$fileName") {
            LandPointTheme {
                SettingsScreen(
                    // Reached as a bottom-bar tab: nothing below it, so no back
                    // arrow — the chrome the app itself shows for this screen.
                    onBack = null,
                    onOpenOfflineMaps = {},
                    onOpenRecentlyDeleted = {},
                    onOpenHelp = {},
                    viewModel = viewModel
                )
            }
        }
    }

    /**
     * Three stored parcels and one binned one. The bin's timestamp is "now",
     * which is nondeterministic, but no surface on this screen renders it — the
     * bin screen does, and that screen is not captured here.
     */
    private fun seedParcels() = runBlocking {
        parcels().forEach { land -> repository.save(land.toEntity()) }
        repository.delete(ARCHIVED_ID)
    }

    /**
     * Room's query executor emits from real background threads, so the settled
     * counts arrive when they arrive. The wait is a real one with a deadline
     * rather than a virtual-time advance, which would return before the database
     * had said anything at all and make the capture a race (the same reasoning
     * the ViewModel tests apply to their waits).
     */
    private fun awaitSettledCounts() {
        runBlocking {
            withContext(Dispatchers.Default) {
                try {
                    withTimeout(10_000) {
                        viewModel.uiState.first { it.landCount == STORED_PARCELS && it.binCount == BINNED_PARCELS }
                    }
                } catch (e: TimeoutCancellationException) {
                    throw AssertionError(
                        "timed out waiting for the seeded counts; last state was " +
                            "landCount=${viewModel.uiState.value.landCount} " +
                            "binCount=${viewModel.uiState.value.binCount}"
                    )
                }
            }
        }
    }

    private fun parcels(): List<Land> = listOf(
        parcel(
            id = "shot-1",
            name = "Sawah Pak Endut",
            description = "Sawah irigasi teknis di Desa Sidakaton",
            createdAt = JAN,
            latitude = -6.5948,
            longitude = 106.7995,
            corners = pentagonAtBogor(),
            areaSqm = 15250.0
        ),
        parcel(
            id = "shot-2",
            name = "Kebun Percobaan",
            description = "Kebun sayur di tepi jalan",
            createdAt = JAN_LATER,
            latitude = -6.175,
            longitude = 106.827,
            corners = squareNearJakarta(),
            areaSqm = 8400.0
        ),
        parcel(
            id = "shot-3",
            name = "Kebun Kopi Kelapa Dua",
            description = "Tanam kopi campur durian",
            createdAt = DEC,
            latitude = -6.5952,
            longitude = 106.8130,
            corners = null
        ),
        parcel(
            id = ARCHIVED_ID,
            name = "Gudang Pak Umar",
            description = "Gudang gabah, sudah disewakan",
            createdAt = DEC_EARLIER,
            latitude = -6.5411,
            longitude = 106.7866,
            corners = squareNearJakarta(),
            areaSqm = 2100.0
        )
    )

    /**
     * One parcel record for the seed. Fixed ids and fixed epoch-millis timestamps
     * mid-month, so no timestamp can drift across a month boundary under any
     * timezone.
     */
    private fun parcel(
        id: String,
        name: String,
        description: String,
        createdAt: Long,
        latitude: Double,
        longitude: Double,
        corners: List<GeoPoint>?,
        areaSqm: Double? = null
    ) = Land(
        id = id,
        name = name,
        description = description,
        notes = "",
        latitude = latitude,
        longitude = longitude,
        altitude = null,
        accuracy = null,
        address = null,
        parcelNumber = null,
        areaSqm = areaSqm,
        geometryType = if (corners == null) GeometryType.POINT else GeometryType.POLYGON,
        // encode() returns null only below three corners; the elvis keeps the
        // type non-null without asserting.
        geometryJson = corners?.let(GeometryCodec::encode) ?: "",
        createdAt = createdAt,
        updatedAt = createdAt,
        photos = emptyList()
    )

    private fun pentagonAtBogor(): List<GeoPoint> = listOf(
        GeoPoint(-6.5948, 106.7995),
        GeoPoint(-6.5952, 106.8010),
        GeoPoint(-6.5960, 106.8022),
        GeoPoint(-6.5968, 106.8008),
        GeoPoint(-6.5962, 106.7989)
    )

    /** Four corners near Jakarta — the same plot the component captures use. */
    private fun squareNearJakarta(): List<GeoPoint> = listOf(
        GeoPoint(-6.175, 106.827),
        GeoPoint(-6.1755, 106.8285),
        GeoPoint(-6.1762, 106.8278),
        GeoPoint(-6.1758, 106.8265)
    )

    private companion object {
        const val ARCHIVED_ID = "shot-4"

        /** Live rows only — the binned parcel is excluded by the DAO's query. */
        const val STORED_PARCELS = 3
        const val BINNED_PARCELS = 1

        // Fixed epoch millis, mid-month, so the dates the seeds carry are the
        // same on every machine and timezone.
        const val JAN_LATER = 1_705_100_000_000
        const val JAN = 1_705_000_000_000
        const val DEC = 1_703_000_000_000
        const val DEC_EARLIER = 1_702_900_000_000
    }
}
