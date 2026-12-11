package com.landpoint.app.ui.agreement

import androidx.ink.strokes.Stroke
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.landpoint.app.R
import com.landpoint.app.data.AgreementStore
import com.landpoint.app.data.LandRepository
import com.landpoint.app.util.AppStrings
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * One finished ink stroke, wrapped so the state machine can count and hold
 * what was drawn without every test needing ink's native geometry underneath.
 *
 * [inputs] is the plain (x, y) trail of the stroke in stroke space — the
 * same numbers ink captured, kept as plain data. [stroke] is the real ink
 * object the rasteriser needs; a test builds one from inputs alone.
 */
class FinishedStroke(val inputs: List<Pair<Float, Float>>, val stroke: Stroke? = null)

/** Where the sketch stands: nothing drawn yet, drawing underway, or saved. */
enum class SketchPhase {
    EMPTY,
    DRAWING,
    SAVING,
    SAVED
}

data class AgreementSketchUiState(
    val phase: SketchPhase = SketchPhase.EMPTY,
    /** How many strokes the sheet holds; the save button lives on this. */
    val strokeCount: Int = 0,
    val isSaving: Boolean = false,
    val message: String? = null
)

/**
 * The boundary-agreement signature screen's state machine.
 *
 * Capture (EMPTY → DRAWING on the first stroke), clear (back to EMPTY, the
 * whole sheet wiped in one tap) and save (DRAWING → SAVING → SAVED, then the
 * screen closes) are the three moves this ViewModel owns. The strokes
 * themselves are captured by ink's InProgressStrokesView on the screen side
 * and handed up one at a time as they finish — the ViewModel counts them,
 * it never holds the ink objects.
 *
 * [SketchSource] is the seam between the state machine and the ink capture:
 * the screen wires it to the real ink view, the test wires it to a fake, so
 * the machine is exercised without a device, exactly as [PhotoStore]'s
 * failure paths are.
 */
interface SketchSource {
    /** Wipes the sheet: every finished stroke goes, in the same frame. */
    fun clearStrokes()
}

/**
 * The half of saving the state machine drives: turn the captured strokes
 * into a stored file and say where it landed. The real [AgreementStore]
 * rasterises ink strokes; the test's fake records the strokes it was given,
 * which is what lets the machine's capture → clear → save moves be
 * exercised without the ink natives underneath.
 *
 * A fun interface, because the production binding is a one-line bridge to
 * the store ( AppModule turns the strokes the machine holds into the ink
 * objects the store rasterises ) and a lambda says that better than a
 * wrapper class.
 */
fun interface SketchSaver {
    /** Returns the stored path, or null when nothing could be written. */
    suspend fun persist(landId: String, strokes: List<FinishedStroke>): String?
}

@HiltViewModel
class AgreementSketchViewModel @Inject constructor(
    private val repository: LandRepository,
    private val strings: AppStrings,
    savedStateHandle: SavedStateHandle,
    private val sketchSaver: SketchSaver
) : ViewModel() {

    private val landId: String = checkNotNull(savedStateHandle["landId"])
    private val message = MutableStateFlow<String?>(null)
    private val phase = MutableStateFlow(SketchPhase.EMPTY)
    private val strokeCount = MutableStateFlow(0)
    private val finishedStrokes = mutableListOf<FinishedStroke>()

    /**
     * The ink sheet this machine drives, attached by the screen after the
     * Hilt graph builds the ViewModel — the view instance is created in the
     * composition, so it cannot ride the constructor. Clear routes through
     * this seam so the sheet the signer sees and the state the machine
     * holds can never disagree.
     */
    private var sketchSource: SketchSource? = null

    /** Wires the sheet. The screen calls this once, right after creating it. */
    fun attachSketchSource(source: SketchSource?) {
        sketchSource = source
    }

    val uiState: StateFlow<AgreementSketchUiState> = combine(
        phase,
        strokeCount,
        message
    ) { phase, strokes, msg ->
        AgreementSketchUiState(
            phase = phase,
            strokeCount = strokes,
            isSaving = phase == SketchPhase.SAVING,
            message = msg
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AgreementSketchUiState()
    )

    /**
     * One stroke lifted from the glass. The ink view calls this the moment a
     * stroke finishes, while it is still in the view's own hands — the
     * ViewModel records it for the save and lets the view keep rendering it
     * until then.
     */
    fun onStrokeFinished(stroke: FinishedStroke) {
        finishedStrokes += stroke
        strokeCount.value = finishedStrokes.size
        if (phase.value == SketchPhase.EMPTY) phase.value = SketchPhase.DRAWING
    }

    /** The whole sheet wiped in one tap, drawing and finished strokes both. */
    fun clear() {
        finishedStrokes.clear()
        strokeCount.value = 0
        phase.value = SketchPhase.EMPTY
        sketchSource?.clearStrokes()
    }

    /**
     * Rasterises the captured strokes and attaches the PNG to the parcel.
     *
     * An empty sheet never reaches the button (the UI disables it), but a
     * racing clear can empty the sheet under a save already in flight, so
     * the guard here is what makes "save with nothing drawn" a message
     * rather than an empty PNG.
     */
    fun save(onSaved: () -> Unit) {
        if (phase.value != SketchPhase.DRAWING || finishedStrokes.isEmpty()) {
            message.value = strings.get(R.string.msg_agreement_empty)
            return
        }
        phase.value = SketchPhase.SAVING
        viewModelScope.launch {
            val path = sketchSaver.persist(landId, finishedStrokes.toList())
            if (path == null) {
                // The sketch is lost but the record is untouched: back to the
                // sheet, which still holds the strokes, so the signer can try
                // again instead of starting over.
                phase.value = SketchPhase.DRAWING
                message.value = strings.get(R.string.msg_agreement_save_failed)
                return@launch
            }
            repository.addPhoto(landId, path, AgreementStore.AGREEMENT_CAPTION)
            phase.value = SketchPhase.SAVED
            onSaved()
        }
    }

    fun consumeMessage() {
        message.value = null
    }
}
