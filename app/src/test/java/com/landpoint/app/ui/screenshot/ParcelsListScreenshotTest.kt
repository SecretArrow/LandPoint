package com.landpoint.app.ui.screenshot

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.landpoint.app.PendingDeletes
import com.landpoint.app.data.LandRepository
import com.landpoint.app.data.PhotoStore
import com.landpoint.app.data.SettingsRepository
import com.landpoint.app.data.db.LandDatabase
import com.landpoint.app.data.export.ImportExportManager
import com.landpoint.app.data.export.PdfExporter
import com.landpoint.app.data.model.GeometryCodec
import com.landpoint.app.data.model.GeometryType
import com.landpoint.app.data.model.Land
import com.landpoint.app.data.model.LandStatus
import com.landpoint.app.data.model.toEntity
import com.landpoint.app.location.LocationProvider
import com.landpoint.app.ui.lands.LandListScreen
import com.landpoint.app.ui.lands.LandListViewModel
import com.landpoint.app.ui.theme.LandPointTheme
import com.landpoint.app.util.AppStrings
import com.landpoint.app.util.GeoPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
 * The Parcels tab — the first screen a returning user lands on — captured with
 * real records behind it. This is the capture the first gate cut deferred: the
 * list is backed by a Room/DataStore ViewModel, so instead of composing parts
 * the test builds the app's own collaborators and seeds its real repository.
 *
 * The seed is six parcels around Bogor and Jakarta in the mixed state a real
 * account drifts into: mostly live with one each disputed and sold, one recorded
 * as a bare point, one with a five-corner boundary for the shape thumbnails, and
 * one already soft-deleted into the recently-deleted bin (which the list hides
 * and the Settings capture counts). The permission card sits above the list
 * because Robolectric's grant model starts with the runtime permission
 * ungranted — the first-run chrome a new user sees — and no location is current,
 * because Robolectric ships location switched off, so no distance is rendered.
 * Both are states the gate should hold as exactly as any other.
 *
 * The repository reads the same in-memory Room database the ViewModel tests
 * build, for one deliberate reason: the app's own database is a process
 * -wide singleton, and Robolectric reuses its classloader across the tests of a
 * run — rows seeded by an earlier class would still be in it. An in-memory
 * instance is fresh for every capture, so what the ViewModel shows depends on
 * this test's seed and nothing else; everything around it is the real wiring,
 * constructed the way the graph constructs it, untouched. Because Room and
 * DataStore emit from background threads, the capture waits for the settled
 * state first (see [awaitSettledState]) —
 * composing before the flows had spoken would capture the loading frame, and
 * could land on either side of the seed.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ParcelsListScreenshotTest {

    private lateinit var context: Context
    private lateinit var db: LandDatabase
    private lateinit var repository: LandRepository
    private lateinit var viewModel: LandListViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LandDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = LandRepository(db.landDao(), PhotoStore(context))
        // The same wiring the screen's own ViewModel resolves from the graph, with
        // the repository and its dependents (import/export, pdf, pending deletes)
        // pointed at the per-test database above.
        viewModel = LandListViewModel(
            repository = repository,
            locationProvider = LocationProvider(context),
            importExport = ImportExportManager(context, repository),
            pdfExporter = PdfExporter(context, AppStrings(context)),
            strings = AppStrings(context),
            settings = SettingsRepository(context),
            pendingDeletes = PendingDeletes(repository)
        )
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    @Test
    @Config(sdk = [34], qualifiers = SCREENSHOT_QUALIFIERS)
    fun parcelsListLightEnglish() {
        capture("parcels_list_light_en.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "in-$SCREENSHOT_QUALIFIERS")
    fun parcelsListLightIndonesian() {
        capture("parcels_list_light_in.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "$SCREENSHOT_QUALIFIERS-night")
    fun parcelsListDarkEnglish() {
        capture("parcels_list_dark_en.png")
    }

    @Test
    @Config(sdk = [34], qualifiers = "in-$SCREENSHOT_QUALIFIERS-night")
    fun parcelsListDarkIndonesian() {
        capture("parcels_list_dark_in.png")
    }

    private fun capture(fileName: String) {
        settleAnimations()
        seedParcels()
        awaitSettledState()
        captureRoboImage("$SCREENSHOT_DIR$fileName") {
            LandPointTheme {
                LandListScreen(
                    onOpenLand = {},
                    onNewLand = {},
                    viewModel = viewModel
                )
            }
        }
    }

    /**
     * Writes the seed through the repository and bins the last parcel the way a
     * delete does — a soft delete with a "now" timestamp, which no surface here
     * renders, so the capture stays deterministic even though the timestamp is
     * not.
     */
    private fun seedParcels() = runBlocking {
        parcels().forEach { land -> repository.save(land.toEntity()) }
        repository.delete(ARCHIVED_ID)
    }

    /**
     * Room's query executor emits from real background threads, so the settled
     * state arrives when it arrives. The wait is a real one with a deadline
     * rather than a virtual-time advance, which would return before the database
     * had said anything at all and make the capture a race (the same reasoning
     * LandListViewModelTest applies to its waits). The count is asserted rather
     * than trusted: five live parcels, the binned one excluded by the DAO.
     */
    private fun awaitSettledState() {
        runBlocking {
            withContext(Dispatchers.Default) {
                try {
                    withTimeout(10_000) {
                        viewModel.uiState.first { !it.isLoading && it.lands.size == LIVE_PARCELS }
                    }
                } catch (e: TimeoutCancellationException) {
                    throw AssertionError(
                        "timed out waiting for the seeded parcels; " +
                            "last state was ${viewModel.uiState.value.lands.map(Land::name)}"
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
            createdAt = JAN_LATER,
            latitude = -6.5948,
            longitude = 106.7995,
            corners = pentagonAtBogor(),
            areaSqm = 15250.0,
            parcelNumber = "051/2024"
        ),
        parcel(
            id = "shot-2",
            name = "Kebun Percobaan",
            description = "Kebun sayur di tepi jalan",
            createdAt = JAN,
            latitude = -6.175,
            longitude = 106.827,
            corners = squareNearJakarta(),
            areaSqm = 8400.0,
            address = "Jl. Raya Puncak KM 77"
        ),
        parcel(
            id = "shot-3",
            name = "Kebun Kopi Kelapa Dua",
            description = "Tanam kopi campur durian",
            createdAt = DEC_LATER,
            latitude = -6.5952,
            longitude = 106.8130,
            status = LandStatus.DISPUTED.key,
            // One bare point: the list's pin thumbnail is part of the screen.
            corners = null
        ),
        parcel(
            id = "shot-4",
            name = "Sawah Sidakaton",
            description = "Sebagian sudah dijual ke pihak ketiga",
            createdAt = DEC,
            latitude = -6.6011,
            longitude = 106.8042,
            status = LandStatus.SOLD.key,
            corners = stripAlongRoad(),
            areaSqm = 9750.0,
            parcelNumber = "112/B"
        ),
        parcel(
            id = "shot-5",
            name = "Tepi Jalan Raya Cibinong",
            description = "Pekarangan rumah ibu",
            createdAt = DEC_EARLIER,
            latitude = -6.4700,
            longitude = 106.8560,
            corners = squareNearCibinong(),
            areaSqm = 4600.0,
            address = "Jl. Merdeka No. 10"
        ),
        parcel(
            id = ARCHIVED_ID,
            name = "Gudang Pak Umar",
            description = "Gudang gabah, sudah disewakan",
            createdAt = DEC_EARLIER_TWO,
            latitude = -6.5411,
            longitude = 106.7866,
            corners = squareNearJakarta(),
            areaSqm = 2100.0
        )
    )

    /**
     * One parcel record for the seed. Fixed ids and fixed epoch-millis timestamps
     * mid-month: the default order groups by month, and a timestamp half a month
     * from either boundary cannot drift across one under any timezone.
     */
    private fun parcel(
        id: String,
        name: String,
        description: String,
        createdAt: Long,
        latitude: Double,
        longitude: Double,
        status: String = LandStatus.ACTIVE.key,
        corners: List<GeoPoint>?,
        areaSqm: Double? = null,
        parcelNumber: String? = null,
        address: String? = null
    ) = Land(
        id = id,
        name = name,
        description = description,
        notes = "",
        latitude = latitude,
        longitude = longitude,
        altitude = null,
        accuracy = null,
        address = address,
        parcelNumber = parcelNumber,
        areaSqm = areaSqm,
        geometryType = if (corners == null) GeometryType.POINT else GeometryType.POLYGON,
        // encode() returns null only below three corners; the elvis keeps the
        // type non-null without asserting.
        geometryJson = corners?.let(GeometryCodec::encode) ?: "",
        status = status,
        createdAt = createdAt,
        updatedAt = createdAt,
        photos = emptyList()
    )

    /**
     * A five-corner rainfed field south of Bogor city — one parcel with more
     * corners than the component capture's four, so the thumbnails on screen are
     * drawn from a shape that is not already pinned elsewhere.
     */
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

    /** A long, narrow sawah strip beside a road — the elongated thumbnail. */
    private fun stripAlongRoad(): List<GeoPoint> = listOf(
        GeoPoint(-6.6011, 106.8038),
        GeoPoint(-6.6012, 106.8055),
        GeoPoint(-6.6016, 106.8054),
        GeoPoint(-6.6015, 106.8037)
    )

    private fun squareNearCibinong(): List<GeoPoint> = listOf(
        GeoPoint(-6.4700, 106.8555),
        GeoPoint(-6.4703, 106.8563),
        GeoPoint(-6.4709, 106.8560),
        GeoPoint(-6.4706, 106.8552)
    )

    private companion object {
        const val ARCHIVED_ID = "shot-6"

        /** Live rows only — the binned parcel is excluded by the DAO's query. */
        const val LIVE_PARCELS = 5

        // Fixed epoch millis, mid-month, so the month headings the default
        // DATE_DESC order draws are the same on every machine and timezone.
        // 1_705_100_000_000 is 12 January 2024 late evening UTC.
        const val JAN_LATER = 1_705_100_000_000
        const val JAN = 1_705_000_000_000
        const val DEC_LATER = 1_703_100_000_000
        const val DEC = 1_703_000_000_000
        const val DEC_EARLIER = 1_702_900_000_000
        const val DEC_EARLIER_TWO = 1_702_800_000_000
    }
}
