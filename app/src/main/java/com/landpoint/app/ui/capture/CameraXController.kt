package com.landpoint.app.ui.capture

import android.content.Context
import android.content.pm.PackageManager
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.io.File
import java.util.concurrent.Executor

/**
 * The camera hardware as the capture screen sees it — and as the ViewModel can
 * fake it on the JVM. `ImageCapture`/`ProcessCameraProvider` are Android-only,
 * so every touchpoint the pipeline (shutter → stamp → persist) depends on is
 * named here instead of reached into directly.
 */
interface CaptureCamera {

    /**
     * Points the live preview at [preview] and binds Preview + ImageCapture to
     * [owner]. Safe to call before the use cases are usable; the work happens
     * when the provider future resolves.
     */
    fun start(preview: PreviewView, owner: LifecycleOwner)

    /** Releases the bound use cases; the screen calls this when it leaves. */
    fun stop()

    /**
     * Writes one JPEG into [file] (from [com.landpoint.app.data.PhotoStore.newCaptureFile])
     * and answers on the result. False means the hardware refused and the
     * capture must not be persisted.
     */
    fun captureToFile(file: File, onResult: (Boolean) -> Unit)

    /**
     * Meters focus and exposure at a tap, given in the [PreviewView]'s own pixel
     * space — the same space a tap gesture on the viewfinder reports.
     */
    fun focusAt(x: Float, y: Float, onResult: (Boolean) -> Unit)

    /**
     * Whether in-app capture is worth offering at all. A device without any
     * camera stays on the intent fallback — which needs no camera permission
     * beyond what the editor already asks, and reports "no camera app" on its
     * own terms.
     */
    fun isAvailable(): Boolean
}

/**
 * The real [CaptureCamera], on CameraX (ADR-004).
 *
 * Kept as thin as the interface allows: everything that decides *what happens
 * to a photo* lives in [PatokCaptureViewModel], everything that makes the
 * hardware produce one lives here. The provider future is resolved on the main
 * thread because binding must happen there, and every callback answers on the
 * main executor so the ViewModel never sees a background thread.
 */
class CameraXController(private val context: Context) : CaptureCamera {

    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var preview: PreviewView? = null

    // Cleared by start, set by stop. The provider listener checks it so a
    // future that resolves after the screen left cannot re-open the camera.
    private var stopped = true

    private val mainExecutor: Executor
        get() = ContextCompat.getMainExecutor(context)

    override fun isAvailable(): Boolean = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

    override fun start(previewView: PreviewView, owner: LifecycleOwner) {
        preview = previewView
        stopped = false
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            {
                if (stopped) return@addListener
                // A device whose camera2 stack disagrees with CameraX fails
                // here rather than at the shutter: the use cases stay unbound,
                // and every later capture answers false through the callback.
                runCatching {
                    val cameraProvider = future.get()
                    val usePreview = Preview.Builder().build().also {
                        it.setSurfaceProvider(previewView.surfaceProvider)
                    }
                    val useCapture = ImageCapture.Builder()
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                        .build()
                    cameraProvider.unbindAll()
                    camera = cameraProvider.bindToLifecycle(
                        owner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        usePreview,
                        useCapture
                    )
                    imageCapture = useCapture
                    provider = cameraProvider
                }
            },
            mainExecutor
        )
    }

    override fun stop() {
        stopped = true
        imageCapture = null
        camera = null
        preview = null
        // Binding rides the destination's lifecycle, so unbinding here is
        // housekeeping rather than correctness — but the camera is the one
        // hardware block the app opens, and there is no reason to hold it a
        // frame longer than the viewfinder is on screen.
        runCatching { provider?.unbindAll() }
        provider = null
    }

    override fun captureToFile(file: File, onResult: (Boolean) -> Unit) {
        val capture = imageCapture
        if (capture == null) {
            onResult(false)
            return
        }
        capture.takePicture(
            ImageCapture.OutputFileOptions.Builder(file).build(),
            mainExecutor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(results: ImageCapture.OutputFileResults) = onResult(true)

                override fun onError(exception: ImageCaptureException) = onResult(false)
            }
        )
    }

    override fun focusAt(x: Float, y: Float, onResult: (Boolean) -> Unit) {
        val control = camera?.cameraControl
        val view = preview
        if (control == null || view == null) {
            onResult(false)
            return
        }
        val point = view.meteringPointFactory.createPoint(x, y)
        // AF + AE together: a boundary-marker close-up usually also needs the
        // exposure to follow the spot the user is aiming at.
        val action = FocusMeteringAction.Builder(
            point,
            FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
        ).build()
        val future = control.startFocusAndMetering(action)
        future.addListener({ onResult(future.get().isFocusSuccessful) }, mainExecutor)
    }
}
