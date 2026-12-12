package com.landpoint.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The side-length switch's DataStore contract: it starts on (a boundary is a
 * measurement before it is a shape), it persists once written, and switching it
 * never moves the distance-unit preference it sits beside in Settings — a
 * display choice must not drag the units that choose the language of the
 * figures it hides.
 *
 * Same harness as the crash-reporting tests: each test gets its own DataStore
 * file through the repository's injectable store parameter.
 */
@RunWith(RobolectricTestRunner::class)
class SettingsRepositorySideLengthsTest {

    private val testScope = CoroutineScope(Job())
    private lateinit var settings: SettingsRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "side-lengths-test-${System.nanoTime()}.preferences_pb")
        val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
            scope = testScope,
            produceFile = { file }
        )
        settings = SettingsRepository(context, dataStore)
    }

    @After
    fun tearDown() {
        testScope.cancel()
    }

    @Test
    fun `side lengths start on`() = runBlocking {
        assertTrue(settings.showSideLengths.first())
    }

    @Test
    fun `the switch persists`() = runBlocking {
        settings.setShowSideLengths(false)
        assertFalse(settings.showSideLengths.first())

        settings.setShowSideLengths(true)
        assertTrue(settings.showSideLengths.first())
    }

    @Test
    fun `switching it leaves the distance units alone`() = runBlocking {
        // The figures are the metres the metric unit writes; hiding them must
        // not also change the language the remaining figures speak.
        settings.setShowSideLengths(false)

        val units = settings.units.first()
        assertTrue(units == SettingsRepository.Units.METRIC)
    }
}
