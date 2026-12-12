package com.landpoint.app.ui.agreement

import android.app.Application
import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.landpoint.app.data.AgreementStore
import com.landpoint.app.data.LandRepository
import com.landpoint.app.data.PhotoStore
import com.landpoint.app.data.db.LandDatabase
import com.landpoint.app.data.model.LandEntity
import com.landpoint.app.util.AppStrings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The state machine the signature sheet is built around: capture (a stroke
 * lands), clear (the whole sheet goes at once), save (the captured strokes
 * become the parcel's PNG). The saver is a fake that records what it was
 * handed, so these run without ink's native geometry — the machine's
 * promises are about counting and ordering, not rasterisation, and those
 * are checked here while the rasteriser's own bounds maths is checked in
 * [AgreementStoreTest].
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AgreementSketchViewModelTest {

    /**
     * uiState is WhileSubscribed: without a collector the state flow never
     * combines, so every assertion reads it through an always-on collector
     * started once in setUp.
     */
    private lateinit var state: AgreementSketchUiState

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var context: Context
    private lateinit var db: LandDatabase
    private lateinit var repository: LandRepository

    /** The always-on uiState collector's scope, cancelled in tearDown. */
    private lateinit var collectorScope: CoroutineScope

    /** What the fake saver was last given, and where it pretends to write. */
    private var persistedStrokes: List<FinishedStroke>? = null
    private var persistOutcome: String? = "/data/agreement.png"

    private val saver = object : SketchSaver {
        override suspend fun persist(landId: String, strokes: List<FinishedStroke>): String? {
            persistedStrokes = strokes
            return persistOutcome
        }
    }

    private lateinit var viewModel: AgreementSketchViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext<Application>()
        db = Room.inMemoryDatabaseBuilder(context, LandDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = LandRepository(db.landDao(), PhotoStore(context))
        repositorySaveFixtures()
        viewModel = AgreementSketchViewModel(
            repository = repository,
            strings = AppStrings(context),
            savedStateHandle = SavedStateHandle(mapOf("landId" to "land-1")),
            sketchSaver = saver
        )
        collectorScope = CoroutineScope(testDispatcher)
        collectorScope.launch { viewModel.uiState.collect { state = it } }
    }

    @After
    fun tearDown() {
        collectorScope.cancel()
        Dispatchers.resetMain()
        db.close()
    }

    /** The parcel whose agreement the sheet signs. */
    private fun repositorySaveFixtures() {
        runBlocking {
            repository.save(
                LandEntity(id = "land-1", name = "Kebun Percobaan", latitude = -6.9, longitude = 107.6)
            )
        }
    }

    @Test
    fun `the sheet starts empty`() = runTest {
        assertEquals(SketchPhase.EMPTY, state.phase)
        assertEquals(0, state.strokeCount)
    }

    @Test
    fun `a stroke lands and the sheet is drawing`() = runTest {
        viewModel.onStrokeFinished(FinishedStroke(listOf(10f to 20f, 30f to 40f)))

        assertEquals(SketchPhase.DRAWING, state.phase)
        assertEquals(1, state.strokeCount)
    }

    @Test
    fun `clear wipes the whole sheet at once`() = runTest {
        viewModel.onStrokeFinished(FinishedStroke(listOf(1f to 2f)))
        viewModel.onStrokeFinished(FinishedStroke(listOf(3f to 4f)))

        viewModel.clear()

        assertEquals(SketchPhase.EMPTY, state.phase)
        assertEquals(0, state.strokeCount)
    }

    @Test
    fun `clear calls through to the sheet's ink source`() = runTest {
        var cleared = 0
        val withSource = AgreementSketchViewModel(
            repository = repository,
            strings = AppStrings(context),
            savedStateHandle = SavedStateHandle(mapOf("landId" to "land-1")),
            sketchSaver = saver
        ).apply {
            attachSketchSource(
                object : SketchSource {
                    override fun clearStrokes() {
                        cleared++
                    }
                }
            )
        }

        withSource.onStrokeFinished(FinishedStroke(listOf(1f to 1f)))
        withSource.clear()

        assertEquals("the ink view must be wiped with the machine", 1, cleared)
    }

    @Test
    fun `save hands the captured strokes to the saver and records the photo`() = runTest {
        viewModel.onStrokeFinished(FinishedStroke(listOf(10f to 20f, 30f to 40f)))
        var saved = 0

        viewModel.save { saved++ }

        // The save writes through Room, whose suspend DAO dispatches to its
        // own executor — the machine's SAVED phase lands a beat after save()
        // returns, on a thread the test does not drive. Awaiting the phase
        // here makes every assertion below read settled state instead of
        // racing the write the way a CI fork does. Twenty seconds, not five:
        // a loaded CI fork (a record run ran the whole suite in parallel with
        // itself on 2026-12-12) can stall the DAO executor well past five,
        // and the wait only ever ends early when the phase lands.
        val settled = withTimeout(20_000) {
            viewModel.uiState.first { it.phase == SketchPhase.SAVED }
        }
        assertEquals(SketchPhase.SAVED, settled.phase)
        assertEquals(1, saved)
        assertEquals(
            "the strokes must arrive in the order they were drawn",
            listOf(10f to 20f, 30f to 40f),
            persistedStrokes?.single()?.inputs
        )
        val land = repository.getLand("land-1")
        assertEquals(1, land?.photos?.size)
        assertTrue(AgreementStore.isAgreementCaption(land?.photos?.first()?.caption ?: ""))
    }

    @Test
    fun `save with nothing drawn is a message, not an empty file`() = runTest {
        viewModel.save { }

        assertEquals(SketchPhase.EMPTY, state.phase)
        assertNull("nothing may be persisted", persistedStrokes)
        assertNotNull("the empty sheet says so", state.message)
    }

    @Test
    fun `a failed save keeps the strokes and returns to the sheet`() = runTest {
        persistOutcome = null
        viewModel.onStrokeFinished(FinishedStroke(listOf(5f to 5f)))
        var saved = 0

        viewModel.save { saved++ }

        assertEquals(0, saved)
        assertEquals(SketchPhase.DRAWING, state.phase)
        assertEquals("the strokes survive the failure", 1, state.strokeCount)
        assertNotNull("the failure says so", state.message)
    }

    @Test
    fun `a message is consumed once`() = runTest {
        persistOutcome = null
        viewModel.onStrokeFinished(FinishedStroke(listOf(1f to 1f)))
        viewModel.save { }

        viewModel.consumeMessage()

        assertNull(state.message)
    }
}
