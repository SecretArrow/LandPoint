package com.landpoint.app.ui.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.camera.view.PreviewView
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.LifecycleOwner
import androidx.test.core.app.ApplicationProvider
import com.landpoint.app.R
import com.landpoint.app.data.PhotoStamper
import com.landpoint.app.data.PhotoStore
import com.landpoint.app.location.LocationData
import com.landpoint.app.util.AppStrings
import com.landpoint.app.util.GeoUtils
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The in-app capture pipeline is only as trustworthy as its handoff: the shutter
 * must produce a file that [PhotoStore] accepts, stamped with the fix the
 * overlay showed, and every failure must be reported rather than dropped. The
 * camera hardware itself is stood in for by [FakeCamera] — the same interface
 * the real CameraX controller implements.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PatokCaptureViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var context: Context
    private lateinit var store: PhotoStore
    private lateinit var stamper: PhotoStamper
    private lateinit var strings: AppStrings
    private lateinit var camera: FakeCamera

    private val fix = LocationData(
        latitude = -6.914744,
        longitude = 107.609810,
        altitude = 768.0,
        accuracy = 4.2f,
        bearing = null,
        provider = "gps",
        timestamp = 1_754_700_000_000L
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        store = PhotoStore(context)
        strings = AppStrings(context)
        stamper = PhotoStamper(context, strings)
        camera = FakeCamera()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        File(context.filesDir, "images").deleteRecursively()
        File(context.cacheDir, "images").deleteRecursively()
    }

    private fun makeViewModel(
        fixes: Flow<LocationData> = emptyFlow(),
        dms: Flow<Boolean> = MutableStateFlow(false)
    ): PatokCaptureViewModel = PatokCaptureViewModel(
        camera = camera,
        photoStore = store,
        photoStamper = stamper,
        strings = strings,
        fixes = fixes,
        coordFormatDms = dms
    )

    /** The shutter work hops to Dispatchers.IO inside [PhotoStore]; wait it out. */
    private fun PatokCaptureViewModel.awaitSettled(): PatokCaptureUiState {
        val deadline = System.currentTimeMillis() + 5_000
        var current = uiState.value
        while (current.isCapturing && System.currentTimeMillis() < deadline) {
            Thread.sleep(10)
            current = uiState.value
        }
        return current
    }

    // ---- The permission gate: plain booleans in, one step out. ----

    @Test
    fun `a granted check opens the viewfinder`() {
        val viewModel = makeViewModel()

        viewModel.onScreenOpened(granted = true)

        assertEquals(CapturePermissionStep.CAN_OPEN, viewModel.uiState.value.permission)
    }

    @Test
    fun `an ungranted check stays at needs request`() {
        val viewModel = makeViewModel()

        viewModel.onScreenOpened(granted = false)

        assertEquals(CapturePermissionStep.NEEDS_REQUEST, viewModel.uiState.value.permission)
    }

    @Test
    fun `a first refusal offers the rationale and a silent refusal blocks`() {
        val viewModel = makeViewModel()
        viewModel.onScreenOpened(granted = false)

        // First refusal: the platform will still ask again, so the screen
        // explains before re-asking.
        viewModel.onPermissionResult(granted = false, shouldShowRationale = true)
        assertEquals(CapturePermissionStep.RATIONALE, viewModel.uiState.value.permission)

        // After Android has stopped asking, the only way back is the settings page.
        viewModel.onPermissionResult(granted = false, shouldShowRationale = false)
        assertEquals(CapturePermissionStep.BLOCKED, viewModel.uiState.value.permission)
    }

    @Test
    fun `granting at any point opens the viewfinder`() {
        val viewModel = makeViewModel()
        viewModel.onScreenOpened(granted = false)
        viewModel.onPermissionResult(granted = false, shouldShowRationale = true)

        viewModel.onPermissionResult(granted = true, shouldShowRationale = false)

        assertEquals(CapturePermissionStep.CAN_OPEN, viewModel.uiState.value.permission)
    }

    @Test
    fun `a re-check that finds no permission cannot demote a blocked screen`() {
        val viewModel = makeViewModel()
        viewModel.onPermissionResult(granted = false, shouldShowRationale = false)
        assertEquals(CapturePermissionStep.BLOCKED, viewModel.uiState.value.permission)

        // Returning from Settings still without the grant must not reset the
        // gate into re-firing the system dialog it refuses to show.
        viewModel.onScreenOpened(granted = false)

        assertEquals(CapturePermissionStep.BLOCKED, viewModel.uiState.value.permission)
    }

    // ---- The shutter: file → stamp → store, with every failure reported. ----

    @Test
    fun `the shutter persists a capture stamped with the overlay's fix`() {
        val viewModel = makeViewModel(fixes = flowOf(fix))
        viewModel.onScreenOpened(granted = true)

        viewModel.onShutter()
        val settled = viewModel.awaitSettled()

        val path = settled.result
        assertNotNull("a good capture must produce a stored path", path)
        val stored = File(requireNotNull(path))
        assertTrue("permanent storage, not cache", stored.absolutePath.startsWith(File(context.filesDir, "images").absolutePath))
        assertTrue(stored.exists() && stored.length() > 0L)
        assertNull("the cache capture is moved, not copied", camera.capturedFile?.takeIf { it.exists() })
        assertNull(settled.message)

        // The stamp ran: the position the overlay showed is in the file's EXIF.
        val exif = ExifInterface(stored.absolutePath)
        val latLong = requireNotNull(exif.latLong) { "no position was written" }
        assertEquals(fix.latitude, latLong[0], 1e-4)
        assertEquals(fix.longitude, latLong[1], 1e-4)
        assertEquals(768.0, exif.getAltitude(0.0), 0.5)
    }

    @Test
    fun `the hardware refusing leaves no result and says so`() {
        camera.captureResult = false
        camera.writeJpeg = false
        val viewModel = makeViewModel(fixes = flowOf(fix))
        viewModel.onScreenOpened(granted = true)

        viewModel.onShutter()
        val settled = viewModel.awaitSettled()

        assertNull(settled.result)
        assertEquals(strings.get(R.string.msg_photo_save_failed), settled.message)
        assertFalse(settled.isCapturing)
    }

    @Test
    fun `a capture the store cannot accept is reported like a failed save`() {
        // The camera "succeeded" but wrote nothing — the empty file is exactly
        // what [PhotoStore.persistCapture] refuses.
        camera.writeJpeg = false
        val viewModel = makeViewModel(fixes = flowOf(fix))
        viewModel.onScreenOpened(granted = true)

        viewModel.onShutter()
        val settled = viewModel.awaitSettled()

        assertNull(settled.result)
        assertEquals(strings.get(R.string.msg_photo_save_failed), settled.message)
    }

    @Test
    fun `the shutter does nothing before the permission lands`() {
        val viewModel = makeViewModel()

        viewModel.onShutter()

        assertNull("no file may be created before the gate opens", camera.capturedFile)
        assertFalse(viewModel.uiState.value.isCapturing)
        assertNull(viewModel.uiState.value.result)
    }

    // ---- Tap-to-focus and the overlay's text. ----

    @Test
    fun `tap-to-focus meters where the viewfinder was tapped, briefly`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val viewModel = makeViewModel()
        viewModel.onScreenOpened(granted = true)

        viewModel.onViewfinderTap(111f, 222f)

        assertEquals(111f to 222f, camera.focusRequest)
        assertEquals(FocusMarker(111f, 222f), viewModel.uiState.value.focus)

        // The ring outlives the answer but not the moment: after the hold it
        // is gone and the next tap starts clean.
        advanceTimeBy(FOCUS_MARKER_MS + 1)
        assertNull(viewModel.uiState.value.focus)
    }

    @Test
    fun `tap-to-focus before the gate opens does nothing`() {
        val viewModel = makeViewModel()

        viewModel.onViewfinderTap(10f, 10f)

        assertNull(camera.focusRequest)
        assertNull(viewModel.uiState.value.focus)
    }

    @Test
    fun `the overlay prints coordinates in the configured format`() {
        // Decimal is pinned literally, so a formatter change cannot drift past
        // the overlay silently; DMS is asserted against the same helper the
        // stamp draws with, which is the whole point of the overlay.
        assertEquals("-6.914744, 107.609810", overlayCoordinateText(fix.latitude, fix.longitude, dms = false))
        assertEquals(
            GeoUtils.formatDMS(fix.latitude, fix.longitude),
            overlayCoordinateText(fix.latitude, fix.longitude, dms = true)
        )
    }

    @Test
    fun `the coordinate-format setting reaches the state the overlay reads`() {
        val viewModel = makeViewModel(dms = MutableStateFlow(true))

        assertEquals(true, viewModel.uiState.value.dms)
    }
}

/**
 * Stands in for the CameraX controller: records what was asked, "writes" the
 * JPEG the hardware would have written, and answers on demand.
 */
private class FakeCamera : CaptureCamera {

    var captureResult = true
    var writeJpeg = true
    var capturedFile: File? = null
    var focusRequest: Pair<Float, Float>? = null

    override fun start(preview: PreviewView, owner: LifecycleOwner) = Unit

    override fun stop() = Unit

    override fun captureToFile(file: File, onResult: (Boolean) -> Unit) {
        capturedFile = file
        if (writeJpeg) {
            // The stamp and the store only work on a real image, so the fake
            // writes what the sensor would have.
            val bitmap = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.WHITE)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            bitmap.recycle()
        }
        onResult(captureResult)
    }

    override fun focusAt(x: Float, y: Float, onResult: (Boolean) -> Unit) {
        focusRequest = x to y
        onResult(true)
    }

    override fun isAvailable(): Boolean = true
}
