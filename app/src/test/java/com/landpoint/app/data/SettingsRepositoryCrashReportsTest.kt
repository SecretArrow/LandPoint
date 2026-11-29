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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The crash-reporting switch's DataStore contract (docs/DECISIONS.md ADR-011):
 * it starts off, it persists once written, and turning it on never moves the
 * three privacy switches that share its group — a report opt-in must not drag
 * anything else with it, just as a photo-location strip must not.
 *
 * Same harness as the coach-mark tests: each test gets its own DataStore file
 * through the repository's injectable store parameter.
 */
@RunWith(RobolectricTestRunner::class)
class SettingsRepositoryCrashReportsTest {

    private val testScope = CoroutineScope(Job())
    private lateinit var settings: SettingsRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.cacheDir, "crash-reports-test-${System.nanoTime()}.preferences_pb")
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
    fun `crash reporting starts off`() = runBlocking {
        assertFalse(settings.privacy.first().crashReports)
    }

    @Test
    fun `the switch persists`() = runBlocking {
        settings.setCrashReports(true)
        assertTrue(settings.privacy.first().crashReports)

        settings.setCrashReports(false)
        assertFalse(settings.privacy.first().crashReports)
    }

    @Test
    fun `opting in leaves the other privacy switches alone`() = runBlocking {
        // stripPhotoLocation ships on; the other two off. The opt-in must not
        // rewrite any of them.
        settings.setCrashReports(true)

        val privacy = settings.privacy.first()
        assertTrue(privacy.crashReports)
        assertTrue(privacy.stripPhotoLocation)
        assertFalse(privacy.appLock)
        assertFalse(privacy.secureScreen)
    }

    @Test
    fun `a new install reports the default privacy group`() = runBlocking {
        val privacy = settings.privacy.first()

        assertEquals(
            SettingsRepository.Privacy(appLock = false, secureScreen = false, stripPhotoLocation = true, crashReports = false),
            privacy
        )
    }
}
