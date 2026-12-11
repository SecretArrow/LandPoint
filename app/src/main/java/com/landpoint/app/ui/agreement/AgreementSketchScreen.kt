package com.landpoint.app.ui.agreement

import android.view.MotionEvent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.ink.authoring.InProgressStrokeId
import androidx.ink.authoring.InProgressStrokesFinishedListener
import androidx.ink.authoring.InProgressStrokesView
import androidx.ink.brush.Brush
import androidx.ink.brush.StockBrushes
import androidx.ink.strokes.Stroke
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.landpoint.app.R

/**
 * The boundary-agreement signature sheet (Phase 10).
 *
 * A full-screen sketch canvas. Ink's [InProgressStrokesView] renders the
 * strokes — wet while they are drawn, and finished ones until they are
 * handed off — while the raw [MotionEvent] stream is forwarded to it through
 * [pointerInteropFilter], the documented bridge between a Compose layout
 * and a View that wants the untouched events. Every finished stroke is
 * handed to the ViewModel, whose Save rasterises the sheet into a PNG
 * attached to the parcel as a photo-like asset. This is deliberately a
 * sketch canvas, not a PDF signing flow: there is no document to
 * countersign, only the pen and the boundary it agrees with.
 *
 * The one view instance lives for the whole screen. Keeping it warm from
 * first stroke to last is what low-latency "wet" ink means; recreating it
 * per recomposition would drop the pool of renderers the library primes on
 * the first stroke, and the first stroke of a signature is exactly the one
 * a signer notices lag on.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun AgreementSketchScreen(onBack: () -> Unit, viewModel: AgreementSketchViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHost = remember { SnackbarHostState() }
    val sheetDescription = stringResource(R.string.agreement_canvas_a11y)

    // The View-based ink capture. Compose hosts it, but the events reach it
    // through the interop filter below, so it is created once, here, and
    // never by the AndroidView factory — the factory runs at attach, when
    // the filter's lambda already needs the instance.
    val context = LocalContext.current
    val inkView = remember(context) { InProgressStrokesView(context) }

    val density = LocalDensity.current
    val inkColor = MaterialTheme.colorScheme.onSurface.toArgb()
    val strokeWidthPx = with(density) { STROKE_WIDTH_DP.dp.toPx() }

    // The pressure-pen stock brush at the sheet's own ink colour: the one
    // stock brush built for handwriting, so pressure (a finger has none,
    // a stylus has plenty) shapes the line the way a pen would. Epsilon at
    // the documented starting point for screen-scale stroke units.
    val brush = remember(inkColor, strokeWidthPx) {
        Brush.createWithColorIntArgb(
            family = StockBrushes.pressurePen(),
            colorIntArgb = inkColor,
            size = strokeWidthPx,
            epsilon = 0.1f
        )
    }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbarHost.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    // Finished strokes are handed to the ViewModel the moment ink finishes
    // them. The view keeps rendering them until removeFinishedStrokes, so
    // the sheet the signer sees never flickers; the IDs are kept here so a
    // Clear can wipe exactly the strokes that are on the glass.
    val finishedIds = remember { mutableStateMapOf<InProgressStrokeId, Unit>() }
    LaunchedEffect(inkView) {
        inkView.addFinishedStrokesListener(
            object : InProgressStrokesFinishedListener {
                override fun onStrokesFinished(strokes: Map<InProgressStrokeId, Stroke>) {
                    for ((id, entry) in strokes) {
                        finishedIds[id] = Unit
                        viewModel.onStrokeFinished(FinishedStroke(readTrail(entry), entry))
                    }
                }
            }
        )
    }

    // The sheet the machine drives: Clear runs through the ViewModel, and
    // the seam wipes the view — cancelled while still wet, removed once
    // finished — so the glass and the state never disagree.
    LaunchedEffect(inkView) {
        viewModel.attachSketchSource(object : SketchSource {
            override fun clearStrokes() {
                inkView.cancelUnfinishedStrokes()
                if (finishedIds.isNotEmpty()) {
                    inkView.removeFinishedStrokes(finishedIds.keys.toSet())
                    finishedIds.clear()
                }
            }
        })
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.agreement_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back)
                        )
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHost) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(R.string.agreement_hint_title),
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    stringResource(R.string.agreement_hint_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Card(
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .semantics { contentDescription = sheetDescription }
                ) {
                    AndroidView(
                        factory = {
                            // eagerInit primes the renderers before the first
                            // stroke instead of charging that cost to it.
                            inkView.eagerInit()
                            inkView
                        },
                        modifier = Modifier.fillMaxSize()
                    )

                    // The transparent sheet in front of the ink view is where
                    // Compose delivers touches. Its events are forwarded to
                    // the ink view untouched — the sheet has no other
                    // gesture, so every event is the pen. Returning true
                    // keeps the whole stream arriving here rather than being
                    // claimed by anything behind the sheet.
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .pointerInteropFilter { event ->
                                forwardToInk(inkView, event, brush)
                                true
                            }
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = {
                        viewModel.clear()
                    },
                    enabled = state.strokeCount > 0 && !state.isSaving,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Text("  " + stringResource(R.string.agreement_clear))
                }
                Button(
                    onClick = { viewModel.save(onBack) },
                    enabled = state.strokeCount > 0 && !state.isSaving,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        Icons.Outlined.Draw,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Text("  " + stringResource(R.string.agreement_save))
                }
            }
        }
    }
}

/**
 * The raw stream to the ink view, by action code. A one-pointer signing
 * sheet: whichever pointer went down is the stroke, and every move and the
 * final up belong to it. The MotionEvent-only overloads keep their own
 * pointer-to-stroke map, so the ids the calls return never need storing.
 */
private fun forwardToInk(view: InProgressStrokesView, event: MotionEvent, brush: Brush): Boolean {
    val pointerId = event.getPointerId(event.actionIndex)
    return when (event.actionMasked) {
        MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
            view.startStroke(event, pointerId, brush)
            true
        }
        MotionEvent.ACTION_MOVE -> view.addToStroke(event, pointerId)
        MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP ->
            view.finishStroke(event, pointerId)
        MotionEvent.ACTION_CANCEL -> view.cancelStroke(event, pointerId)
        else -> false
    }
}

/** The (x, y) trail of a finished stroke, as plain data for the state machine. */
private fun readTrail(stroke: Stroke): List<Pair<Float, Float>> {
    val batch = stroke.inputs
    val trail = ArrayList<Pair<Float, Float>>(batch.size)
    for (index in 0 until batch.size) {
        trail += batch[index].x to batch[index].y
    }
    return trail
}

/** The pressure-pen width the signature is drawn with, in dp. */
private const val STROKE_WIDTH_DP = 6
