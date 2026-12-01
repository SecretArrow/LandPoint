package com.landpoint.app.ui.capture

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.landpoint.app.R
import com.landpoint.app.data.PhotoStamper
import com.landpoint.app.data.PhotoStore
import com.landpoint.app.data.SettingsRepository
import com.landpoint.app.data.StampData
import com.landpoint.app.location.LocationData
import com.landpoint.app.ui.container
import com.landpoint.app.util.AppStrings
import com.landpoint.app.util.GeoUtils
import java.io.File
import kotlin.coroutines.resume
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Where the CAMERA permission conversation stands.
 *
 * The state machine lives in [PatokCaptureViewModel] — plain booleans in,
 * one of these out — so the gate (can open / ask / explain / blocked) is
 * testable without an Activity. The screen only translates Android's answers.
 */
enum class CapturePermissionStep {
    /** Permission held; bind the viewfinder. */
    CAN_OPEN,

    /** Never asked. The screen fires the system dialog once. */
    NEEDS_REQUEST,

    /** Refused, but the system will still ask; explain before re-asking. */
    RATIONALE,

    /** Refused for good; only the system settings page can grant it now. */
    BLOCKED
}

/** One tap-to-focus landing point, in the viewfinder's own pixel space. */
data class FocusMarker(val x: Float, val y: Float)

data class PatokCaptureUiState(
    val permission: CapturePermissionStep = CapturePermissionStep.NEEDS_REQUEST,
    /**
     * The live fix the overlay shows, and the one a capture is stamped with.
     * Null until the receiver reports a position — the screen shows a waiting
     * line rather than pretending to know where the phone is.
     */
    val fix: LocationData? = null,
    /** Mirrors the coordinate-format setting, so the overlay reads like the app. */
    val dms: Boolean = false,
    /** True from shutter press until the photo is persisted or given up on. */
    val isCapturing: Boolean = false,
    /** Where tap-to-focus landed, drawn for [FOCUS_MARKER_MS] and then gone. */
    val focus: FocusMarker? = null,
    /**
     * The stored path once the capture is in [com.landpoint.app.data.PhotoStore].
     * The screen hands it back to the editor and pops; null means still working.
     */
    val result: String? = null,
    /** Snackbar text; null when there is nothing to say. */
    val message: String? = null
)

/**
 * The in-app patok capture (Phase 9, ADR-004).
 *
 * The shutter runs the same pipeline the intent path does — a capture file in
 * cache dir, [PhotoStamper] burning the position in, [PhotoStore.persistCapture]
 * moving it into permanent storage — with one difference: the fix it stamps is
 * the live one the overlay showed while framing, not the editor form's stored
 * coordinates, because the whole point of the viewfinder is that what the user
 * sees on screen is what the photo ends up claiming.
 */
class PatokCaptureViewModel(
    camera: CaptureCamera,
    private val photoStore: PhotoStore,
    private val photoStamper: PhotoStamper,
    private val strings: AppStrings,
    /** The live position feed, from [com.landpoint.app.location.LocationProvider.observeLocation]. */
    fixes: Flow<LocationData>,
    /** The coordinate-format setting, already reduced to "DMS?". */
    coordFormatDms: Flow<Boolean>
) : ViewModel() {

    private val _uiState = MutableStateFlow(PatokCaptureUiState())
    val uiState: StateFlow<PatokCaptureUiState> = _uiState.asStateFlow()

    /**
     * The hardware handle, exposed for the screen to bind the preview to and
     * unbind on leave. The ViewModel owns the capture decisions; the screen
     * owns the viewfinder's lifecycle — this is the seam between them.
     */
    val camera: CaptureCamera = camera

    /** Held so a second shutter press cannot race the first capture. */
    private var captureJob: Job? = null
    private var focusJob: Job? = null

    init {
        // Display-only preferences, folded into the state the screen reads —
        // the same shape the editor uses for the same settings.
        viewModelScope.launch {
            fixes.collect { fix -> _uiState.update { it.copy(fix = fix) } }
        }
        viewModelScope.launch {
            coordFormatDms.collect { dms -> _uiState.update { it.copy(dms = dms) } }
        }
    }

    /**
     * Called when the screen appears and again whenever the app returns to the
     * front (the permission may have been granted in Settings while we were
     * away). [granted] only ever promotes the gate: a check that finds no
     * permission cannot demote a blocked screen, only a request result can.
     */
    fun onScreenOpened(granted: Boolean) {
        if (!granted) return
        _uiState.update { it.copy(permission = CapturePermissionStep.CAN_OPEN) }
    }

    /**
     * The system dialog's answer. A first refusal always reports a rationale —
     * the platform will still ask — and once Android stops asking,
     * [shouldShowRationale] comes back false and the settings page is the only
     * way back.
     */
    fun onPermissionResult(granted: Boolean, shouldShowRationale: Boolean) {
        _uiState.update {
            when {
                granted -> it.copy(permission = CapturePermissionStep.CAN_OPEN)
                shouldShowRationale -> it.copy(permission = CapturePermissionStep.RATIONALE)
                else -> it.copy(permission = CapturePermissionStep.BLOCKED)
            }
        }
    }

    /**
     * Tap-to-focus. The marker is shown for [FOCUS_MARKER_MS] regardless of
     * whether the hardware confirmed — a focus that "failed" still tells the
     * user where the metering landed, and the next tap replaces it.
     */
    fun onViewfinderTap(x: Float, y: Float) {
        if (_uiState.value.permission != CapturePermissionStep.CAN_OPEN) return
        _uiState.update { it.copy(focus = FocusMarker(x, y)) }
        camera.focusAt(x, y) { /* answered or not, the marker timing decides */ }
        focusJob?.cancel()
        focusJob = viewModelScope.launch {
            delay(FOCUS_MARKER_MS)
            _uiState.update { if (it.focus?.x == x && it.focus?.y == y) it.copy(focus = null) else it }
        }
    }

    /**
     * Shutter. Writes a JPEG into a fresh cache file, stamps it with the fix
     * the overlay was showing, and persists it through [PhotoStore] — the same
     * handoff the intent path makes once the system camera has written its file.
     */
    fun onShutter() {
        val state = _uiState.value
        if (captureJob?.isActive == true || state.permission != CapturePermissionStep.CAN_OPEN) return

        _uiState.update { it.copy(isCapturing = true, message = null) }
        captureJob = viewModelScope.launch {
            val file = photoStore.newCaptureFile()
            val captured = captureToFile(file)
            if (!captured) {
                _uiState.update {
                    it.copy(
                        isCapturing = false,
                        message = strings.get(R.string.msg_photo_save_failed)
                    )
                }
                return@launch
            }
            // Stamped before it is filed away, so the copy kept on disk is the
            // stamped one and no unstamped original survives anywhere.
            stampIfPossible(file)
            val path = photoStore.persistCapture(file)
            _uiState.update {
                if (path != null) {
                    it.copy(isCapturing = false, result = path)
                } else {
                    it.copy(
                        isCapturing = false,
                        message = strings.get(R.string.msg_photo_save_failed)
                    )
                }
            }
        }
    }

    fun consumeMessage() = _uiState.update { it.copy(message = null) }

    /** The callback-answering hardware, bridged into a suspension point. */
    private suspend fun captureToFile(file: File): Boolean = suspendCancellableCoroutine { cont ->
        camera.captureToFile(file) { ok -> cont.resume(ok) }
    }

    /**
     * Burns the fix the overlay showed into the capture.
     *
     * Skipped when the receiver has no fix — an unstamped photo is fine, but a
     * photo stamped with coordinates it was not taken at is not (the same rule
     * the editor applies to the intent path). No address line: a geocoder call
     * between shutter and save would hold the photo hostage to the network, and
     * the coordinates are what the stamp is for.
     */
    private suspend fun stampIfPossible(file: File) {
        val state = _uiState.value
        val fix = state.fix ?: return
        photoStamper.stamp(
            file,
            StampData(
                latitude = fix.latitude,
                longitude = fix.longitude,
                accuracyM = fix.accuracy,
                altitudeM = fix.altitude,
                takenAt = System.currentTimeMillis(),
                address = null,
                dms = state.dms
            )
        )
    }

    companion object {
        val Factory = viewModelFactory {
            initializer {
                val c = container()
                PatokCaptureViewModel(
                    camera = c.captureCamera,
                    photoStore = c.photoStore,
                    photoStamper = c.photoStamper,
                    strings = c.strings,
                    fixes = c.locationProvider.observeLocation(),
                    coordFormatDms = c.settings.coordFormat.map {
                        it == SettingsRepository.CoordFormat.DMS
                    }
                )
            }
        }
    }
}

/**
 * The one coordinate line the overlay prints, in the app's configured format.
 *
 * Deliberately the same [GeoUtils] helpers the stamp draws with: what the user
 * aimed at and what the JPEG ends up claiming must be *the same text*, or the
 * overlay has lied once one of them drifts.
 */
internal fun overlayCoordinateText(latitude: Double, longitude: Double, dms: Boolean): String =
    if (dms) GeoUtils.formatDMS(latitude, longitude) else GeoUtils.formatDecimal(latitude, longitude)

/** How long the tap-to-focus ring stays on screen, long enough to be read. */
internal const val FOCUS_MARKER_MS = 1_200L
