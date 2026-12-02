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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The basemap preference round trip, which the new Settings section writes
 * through the same repository the map screens' sheet does.
 *
 * A choice made in Settings and a choice made on the map screen are one
 * preference, so this is the contract both depend on: nothing chosen is null,
 * a choice is whatever was last written, and the fifth style — OSM's raster
 * tiles — persists under its own key like the rest.
 *
 * Each test gets its own DataStore file through the repository's injectable
 * store parameter, so nothing here shares state with the production singleton
 * or with another test's file.
 */
@RunWith(RobolectricTestRunner::class)
class SettingsRepositoryBasemapTest {

    private val testScope = CoroutineScope(Job())
    private lateinit var settings: SettingsRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "basemap-test-${System.nanoTime()}.preferences_pb")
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
    fun `nothing is chosen until something is`() = runBlocking {
        assertNull(settings.basemap.first())
    }

    @Test
    fun `a choice survives a later read`() = runBlocking {
        settings.setBasemap(BasemapMode.OSM)

        assertEquals(BasemapMode.OSM, settings.basemap.first())
        assertEquals(BasemapMode.OSM, settings.basemap.first())
    }

    @Test
    fun `a later choice replaces the earlier one`() = runBlocking {
        settings.setBasemap(BasemapMode.SATELLITE)
        settings.setBasemap(BasemapMode.OSM)

        assertEquals(BasemapMode.OSM, settings.basemap.first())
    }
}
