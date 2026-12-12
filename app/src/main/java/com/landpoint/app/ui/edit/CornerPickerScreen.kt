package com.landpoint.app.ui.edit

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.East
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.North
import androidx.compose.material.icons.filled.South
import androidx.compose.material.icons.filled.West
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.EditLocationAlt
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.GpsFixed
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.landpoint.app.R
import com.landpoint.app.data.SettingsRepository
import com.landpoint.app.ui.components.BasemapSheet
import com.landpoint.app.ui.components.CoachMarkOverlay
import com.landpoint.app.ui.components.CoachMarkViewModel
import com.landpoint.app.ui.components.LandMap
import com.landpoint.app.ui.components.MapAttribution
import com.landpoint.app.ui.components.MapControl
import com.landpoint.app.ui.components.MapCorner
import com.landpoint.app.ui.components.MapCrosshair
import com.landpoint.app.ui.components.MapFitAction
import com.landpoint.app.ui.components.MapFix
import com.landpoint.app.ui.components.MapPrefsViewModel
import com.landpoint.app.ui.components.MapScaleBar
import com.landpoint.app.ui.components.MapShape
import com.landpoint.app.ui.components.MapSideControls
import com.landpoint.app.ui.components.MapStyleAction
import com.landpoint.app.ui.components.MapTap
import com.landpoint.app.ui.components.MapTopChrome
import com.landpoint.app.ui.components.PARCEL_ZOOM
import com.landpoint.app.ui.components.rememberCoachMark
import com.landpoint.app.ui.components.rememberLandMapController
import com.landpoint.app.ui.components.rememberMapPrefs
import com.landpoint.app.ui.theme.Motion
import com.landpoint.app.ui.theme.Spacing
import com.landpoint.app.util.AreaFormat
import com.landpoint.app.util.GeoPoint
import com.landpoint.app.util.GeoUtils
import com.landpoint.app.util.Localization
import com.landpoint.app.util.MarkSource
import com.landpoint.app.util.PendingMark
import com.landpoint.app.util.Placement
import com.landpoint.app.util.PreviewRing

/**
 * How close a tap has to be to an outline to count as landing *on* it rather
 * than beside it. Smaller than a touch target on purpose: overshooting turns an
 * intended new corner into a corner inserted mid-ring, which is the more
 * surprising of the two mistakes.
 */
private val EDGE_TOUCH_TARGET = 20.dp

/**
 * Picks boundary corners on a map that fills the screen.
 *
 * Every corner now arrives through here — tapped, typed off a certificate,
 * measured as a bearing, averaged from the receiver or copied from the parcel
 * next door — because all five used to be able to write a corner without the
 * user ever seeing that spot on their own land.
 *
 * Nothing here commits on contact. A touch, a button or a dialog *hangs a mark*:
 * a ring drawn on top of the map that can be dragged under a finger, nudged a
 * tenth of a metre at a time, and then used or thrown away. Two levels of "not
 * yet" — the mark is not a corner until Use, and the draft is not the boundary
 * until Done — so backing out of either loses only what was provisional.
 *
 * The screen is the map. Placing a corner means judging a spot against a tree, a
 * roof line or the edge of a field, and every strip of chrome is a strip of that
 * judgement taken away — so what stays on screen while nothing is happening is a
 * scale bar, the map's credit, and icons.
 */
@Composable
fun CornerPickerScreen(
    state: LandEditUiState,
    currentLocation: GeoPoint?,
    onMessageShown: () -> Unit,
    onHintShown: () -> Unit,
    onPlaceMark: (Double, Double, Double) -> Unit,
    onMoveMark: (Double, Double, Double) -> Unit,
    onNudgeMark: (Double) -> Unit,
    onMarkStep: (Double) -> Unit,
    onMarkFromFix: () -> Unit,
    onMarkTyped: (String, String, Double) -> Int?,
    onMarkFromBearing: (Int, String, String) -> Int?,
    onUseMark: () -> Unit,
    onDiscardMark: () -> Unit,
    onLoadNeighbours: () -> Unit,
    onTakeFromNeighbour: (String, Set<Int>) -> Unit,
    onMoveCorner: (String, Double, Double) -> Unit,
    onSelectCorner: (String) -> Unit,
    onDeleteSelected: () -> Unit,
    onDeleteCorner: (String) -> Unit,
    onUndoDelete: () -> Unit,
    onCornerPhoto: (String) -> Unit = {},
    onUndo: () -> Unit,
    onClear: () -> Unit,
    onDone: () -> Unit,
    onCancel: () -> Unit,
    // The graph builds this in the app; the screenshot gate passes one of its
    // own, because Roborazzi's capture Activity has no Hilt factory behind it
    // for the hiltViewModel() default to reach.
    coachMarkViewModel: CoachMarkViewModel = hiltViewModel(),
    mapPrefsViewModel: MapPrefsViewModel = hiltViewModel()
) {
    val accent = MaterialTheme.colorScheme.primary.toArgb()
    val highlight = MaterialTheme.colorScheme.tertiary.toArgb()

    val mark = state.pendingMark

    // One step of undo before the screen closes. Someone who has lined a mark up
    // and then reaches for back nearly always means "not that spot", and closing
    // the whole picker would take the draft with it.
    //
    // Once there are corners on the ground, back keeps them: the draft is what
    // the user came here to draw, so leaving the picker commits it back to the
    // boundary rather than asking them to find and press a separate "use this
    // boundary" button. A back press with nothing drawn leaves the boundary as
    // it was — there is no draft to commit, and closing is the only honest
    // outcome. This mirrors the rule the explicit Done button used to apply,
    // so back now does exactly what Done did, with one fewer step.
    val stepBack: () -> Unit = {
        if (mark != null) {
            onDiscardMark()
        } else if (state.draftBoundary.isNotEmpty()) {
            onDone()
        } else {
            onCancel()
        }
    }
    BackHandler(onBack = stepBack)

    val prefs = rememberMapPrefs(mapPrefsViewModel)
    val controller = rememberLandMapController()

    // The first-visit explanation of the mark-source buttons. Its card joins the
    // bottom column as its first child, so it renders directly above the controls
    // it describes — over the map, never covering a button — and the screen
    // behind it stays usable (docs/IMPLEMENTATION_PLAN.md, Phase 4).
    val pickerCoach = rememberCoachMark(
        SettingsRepository.CoachMark.PICKER_SOURCES,
        viewModel = coachMarkViewModel
    )

    var dialog by remember { mutableStateOf<PickerDialog?>(null) }

    // A finger is a fixed size on the glass and a wildly varying distance on the
    // ground, so how far a mark may reach for a side can only be answered at the
    // zoom it was placed at. Taps get this from the map view; the buttons here
    // have to work it out from the scale in force when they are pressed, which is
    // why it is a lambda rather than a value read during composition.
    val tolerancePx = with(LocalDensity.current) { EDGE_TOUCH_TARGET.toPx() }
    val reach: () -> Double = { controller.metresPerPixel * tolerancePx }

    // Where to open, and where the fit button goes back to: the corners already
    // drawn, else the coordinates the form holds, else the phone.
    val framePoints: List<GeoPoint> = remember(
        state.draftPoints,
        state.latitude,
        state.longitude,
        currentLocation
    ) {
        state.draftPoints.ifEmpty {
            val formLat = state.latitude.toDoubleOrNull()
            val formLon = state.longitude.toDoubleOrNull()
            when {
                state.hasCoordinates && formLat != null && formLon != null ->
                    listOf(GeoPoint(formLat, formLon))
                currentLocation != null -> listOf(currentLocation)
                else -> emptyList()
            }
        }
    }

    val shapes = remember(state.draftPoints) {
        listOf(MapShape(id = DRAFT_SHAPE_ID, points = state.draftPoints))
    }

    val corners = remember(state.draftBoundary, state.selectedCornerId) {
        state.draftBoundary.mapIndexed { index, corner ->
            MapCorner(
                id = corner.id,
                latitude = corner.point.latitude,
                longitude = corner.point.longitude,
                label = (index + 1).toString(),
                selected = corner.id == state.selectedCornerId
            )
        }
    }
    // The dashed preview: once a corner stands and a mark hangs, the map draws
    // the side from the last committed corner to the mark, and — past the
    // second corner — the closing edge back to the first. It is what makes a
    // new corner read as "this is the shape I am about to make" rather than as
    // a stray line. Recomputed with the mark and the draft so it follows the
    // finger and the confirm bar's answer in lockstep.
    val preview = remember(state.draftPoints, mark?.point) {
        PreviewRing.segments(state.draftPoints, mark?.point)
    }
    val fix = currentLocation?.let {
        MapFix(latitude = it.latitude, longitude = it.longitude, accuracyM = it.accuracyM)
    }

    // Touching a spot on the glass is not a gesture a screen reader can offer, so
    // the description says how many corners stand and then how to do the whole job
    // without the map: place a mark at the centre, walk it there with the four
    // arrows, or type the coordinates in. All three now live on this screen.
    //
    val mapDescription = stringResource(
        R.string.picker_a11y_map,
        pluralStringResource(
            R.plurals.boundary_corners,
            state.draftBoundary.size,
            state.draftBoundary.size
        )
    )

    // Declared, not inlined at the call site, so the Unit coercion on the lambda
    // is plain to read. The editor supplies the position; there is nothing to ask
    // for here, so with no fix yet there is no button either.
    val jumpToLocation: (() -> Unit)? = currentLocation?.let { here ->
        { controller.frame(listOf(here), PARCEL_ZOOM, animated = true) }
    }

    // The form's snackbar host is not composed while this screen is up, so a
    // message raised here — a fix that never arrived, a boundary that cannot be
    // finished with a mark still hanging — had nowhere to appear until the picker
    // closed. It gets its own host.
    val snackbarHost = remember { SnackbarHostState() }
    val undoLabel = stringResource(R.string.action_undo)
    LaunchedEffect(state.message) {
        val text = state.message ?: return@LaunchedEffect
        // Whether this particular message is one an Undo can act on. Set by the
        // ViewModel for a single-corner delete and cleared by anything that would
        // make the saved deletion stale, so the snackbar only shows the action
        // button while restoring the corner is still meaningful. Read once, now:
        // by the time the snackbar is dismissed the window may have moved on, and
        // offering Undo then would be a button that does nothing.
        val undoable = state.undoAvailable
        // Shown first, consumed after — the order matters. onMessageShown used to
        // run before the show: consuming clears state.message, the next frame
        // re-keys this effect, the re-key cancels the showSnackbar caller
        // mid-display, and cancelling the caller is what SnackbarHostState.
        // showSnackbar's finally treats as "take the snackbar away" — so a
        // refusal like "too close to corner #2" flashed for a single frame and
        // was gone before anyone could read which corner it named. Holding the
        // key for the snackbar's whole life keeps the refusal on screen, and the
        // consume afterwards only re-arms the effect once the offer is done.
        val result = snackbarHost.showSnackbar(
            message = text,
            actionLabel = if (undoable) undoLabel else null,
            // Short (~1.5 s by default) is enough for a delete the user meant: the
            // badge is a deliberate tap, and an Undo offered for much longer would
            // sit on top of the map the user is now working on. The corner is gone
            // the moment the badge is tapped; this is only the chance to take it
            // back, not a delayed delete.
            duration = SnackbarDuration.Short
        )
        onMessageShown()
        if (result == SnackbarResult.ActionPerformed) onUndoDelete()
    }

    // Framed once per opening of the picker, and kept across rotation.
    LaunchedEffect(framePoints) { controller.frameOnce(framePoints, PARCEL_ZOOM) }

    Box(modifier = Modifier.fillMaxSize()) {
        LandMap(
            style = prefs.style,
            controller = controller,
            accentColour = accent,
            modifier = Modifier.fillMaxSize(),
            shapes = shapes,
            corners = corners,
            fix = fix,
            pending = mark?.point,
            selectedColour = highlight,
            contentDescription = mapDescription,
            touchTolerance = EDGE_TOUCH_TARGET,
            preview = preview,
            // The stored side-length preference, applied while the boundary is
            // being drawn: the dashed preview sides carry their figures the
            // moment they are stood up, when asked for — the length is what
            // the person standing on the ground came here to check.
            showEdgeLabels = prefs.showSideLengths,
            onTap = { tap ->
                when (tap) {
                    // Selects rather than swallowing the tap: a mistaken corner in
                    // the middle of a ring used to be removable only by clearing
                    // the lot.
                    is MapTap.Corner -> onSelectCorner(tap.id)
                    // The "×" badge on a corner. Reported by the map's tap dispatcher
                    // *before* a corner select would be, and only when the finger
                    // landed on the badge rather than on the dot — so a delete here is
                    // the user meaning one, not a tap that drifted off the dot.
                    // Immediate: undo lives in the snackbar this screen already
                    // raises for `state.message`, not in a confirmation dialog.
                    is MapTap.CornerDelete -> onDeleteCorner(tap.id)
                    // Hangs a mark, or moves the one already hanging. Nothing is
                    // written to the draft by touching the map at all.
                    is MapTap.Ground ->
                        onPlaceMark(tap.point.latitude, tap.point.longitude, tap.toleranceM)
                    else -> Unit
                }
            },
            // Dragging a corner repositions it through `onMoveCorner`. The
            // dragger's own short-press path reports the same `MapTap.Corner`
            // that a click would, so `onTap` above is the single place that
            // decides what a corner touch means.
            onMoveCorner = onMoveCorner,
            onMovePending = { latitude, longitude -> onMoveMark(latitude, longitude, reach()) }
        )

        // The sight the "place a mark here" button aims: gone once there is a mark,
        // because from then on the thing being positioned is the mark itself.
        if (mark == null) {
            MapCrosshair(modifier = Modifier.align(Alignment.Center), pulsing = true)
        }

        Column(modifier = Modifier.align(Alignment.TopStart).fillMaxWidth()) {
            MapTopChrome(
                onBack = stepBack,
                title = stringResource(R.string.corner_picker_title),
                actions = {
                    MapControl(
                        icon = Icons.Default.Info,
                        contentDescription = stringResource(R.string.corner_picker_about_accuracy),
                        onClick = { dialog = PickerDialog.About }
                    )
                    MapFitAction { controller.frame(framePoints, PARCEL_ZOOM, animated = true) }
                    MapStyleAction { prefs.showSheet() }
                }
            )

            // Once, on the first opening ever, and then never again — the flag
            // behind it was already written when the picker opened, so a process
            // death mid-sentence does not bring it back. Everything it says is
            // still available afterwards behind the ⓘ.
            if (state.showCornerHint) {
                PickerNotice(
                    text = stringResource(R.string.corner_picker_tap_hint),
                    onDismiss = onHintShown,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
                )
            }
        }

        MapSideControls(
            modifier = Modifier.align(Alignment.CenterEnd),
            onZoomIn = controller::zoomIn,
            onZoomOut = controller::zoomOut,
            onMyLocation = jumpToLocation
        )

        Column(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            // First child on purpose: the column is bottom-anchored, so the card
            // hangs above the controls it explains instead of over them, and a
            // tap meant for a source button can never land on the card.
            if (pickerCoach.visible) {
                CoachMarkOverlay(
                    title = stringResource(R.string.coachmark_picker_title),
                    body = stringResource(R.string.coachmark_picker_body),
                    dismissLabel = stringResource(R.string.coachmark_dismiss),
                    dontShowAgainLabel = stringResource(R.string.coachmark_dont_show_again),
                    onDismiss = pickerCoach.dismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.md)
                )
            }
            SnackbarHost(snackbarHost, modifier = Modifier.fillMaxWidth())
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                // Always. Hiding it while the tools were open was half the reason a
                // 10 m scale bar was never seen: the bar only reaches 10 m at zoom
                // 19, which is exactly where a corner gets placed.
                MapScaleBar(controller = controller, imperial = prefs.imperial)
                Box(modifier = Modifier.weight(1f))
                MapAttribution(prefs.mode)
            }

            val sources = markSources(
                state = state,
                onFromFix = onMarkFromFix,
                onByNumbers = { dialog = PickerDialog.Coordinates },
                onByBearing = { from -> dialog = PickerDialog.Bearing(from) },
                onFromNeighbour = {
                    onLoadNeighbours()
                    dialog = PickerDialog.Neighbours
                }
            )

            // The swap between "place a mark" and "use this mark" is the heart of
            // the picker, and a hard cut made it feel like two screens. A single
            // short slide + fade — the same clock every sheet uses — turns the
            // hanging mark into one continuous gesture: the controls rise in as
            // the mark is hung, and sink back out as it is committed or thrown
            // away. The mark-absent state slides up from the bottom (it is the
            // resting state), the mark-present state slides down from the top
            // (it is the response to the user's placement).
            AnimatedContent(
                targetState = mark == null,
                transitionSpec = {
                    val enterIdle = slideInVertically(
                        animationSpec = Motion.tweenStandard(),
                        initialOffsetY = { it }
                    ) + fadeIn(animationSpec = Motion.tweenStandard())
                    val enterMark = slideInVertically(
                        animationSpec = Motion.tweenStandard(),
                        initialOffsetY = { -it }
                    ) + fadeIn(animationSpec = Motion.tweenStandard())
                    val exitIdle = slideOutVertically(
                        animationSpec = Motion.tweenStandard(),
                        targetOffsetY = { -it }
                    ) + fadeOut(animationSpec = Motion.tweenStandard())
                    val exitMark = slideOutVertically(
                        animationSpec = Motion.tweenStandard(),
                        targetOffsetY = { it }
                    ) + fadeOut(animationSpec = Motion.tweenStandard())
                    if (targetState) {
                        // entering the idle state: rise in from below.
                        enterIdle togetherWith exitMark
                    } else {
                        // entering the mark state: drop in from above.
                        enterMark togetherWith exitIdle
                    }.using(
                        // Size transforms make the card jump as the taller mark
                        // panel swaps in; a fade across the size change is
                        // smoother than an animated grow.
                        SizeTransform(clip = false)
                    )
                },
                label = "pickerControls"
            ) { idle ->
                if (idle) {
                    IdleControls(
                        state = state,
                        sources = sources,
                        onPlaceMark = {
                            controller.centerTarget()?.let {
                                onPlaceMark(it.latitude, it.longitude, reach())
                            }
                        },
                        onDeleteSelected = onDeleteSelected,
                        onPhotoSelected = { state.selectedCornerId?.let(onCornerPhoto) },
                        onUndo = onUndo,
                        onClear = onClear
                    )
                } else {
                    // The content runs only when targetState is false, i.e. the
                    // mark is non-null at this point. The let keeps that
                    // contract explicit rather than asserting it with !! — the
                    // picker never renders MarkControls without a mark.
                    mark?.let { nonNullMark ->
                        MarkControls(
                            state = state,
                            mark = nonNullMark,
                            sources = sources,
                            onNudgeMark = onNudgeMark,
                            onMarkStep = onMarkStep,
                            onUseMark = onUseMark,
                            onDiscardMark = onDiscardMark
                        )
                    }
                }
            }
        }

        if (prefs.sheetVisible) {
            BasemapSheet(
                current = prefs.mode,
                hasVectorMap = prefs.hasVectorMap,
                onPick = prefs::select,
                onDismiss = prefs::hideSheet
            )
        }

        when (val open = dialog) {
            null -> Unit

            PickerDialog.About -> AboutAccuracyDialog(
                onlineTiles = prefs.provider?.needsNetwork == true,
                onDismiss = { dialog = null }
            )

            // No corner number in the title: which corner these figures become is
            // decided by where they land, and the confirm bar says so once the mark
            // is on the map.
            PickerDialog.Coordinates -> CornerCoordinateDialog(
                number = null,
                inserting = false,
                initial = null,
                onDismiss = { dialog = null },
                onConfirm = { latitude, longitude ->
                    val refusal = onMarkTyped(latitude, longitude, reach())
                    if (refusal == null) dialog = null
                    refusal
                }
            )

            is PickerDialog.Bearing -> {
                val origin = state.draftPoints.getOrNull(open.fromIndex)
                // Undo or clear can take the corner away from under an open dialog.
                LaunchedEffect(origin == null) { if (origin == null) dialog = null }
                if (origin != null) {
                    CornerBearingDialog(
                        fromNumber = open.fromIndex + 1,
                        newNumber = open.fromIndex + 2,
                        origin = origin,
                        onDismiss = { dialog = null },
                        onConfirm = { bearing, distance ->
                            val refusal = onMarkFromBearing(open.fromIndex, bearing, distance)
                            if (refusal == null) dialog = null
                            refusal
                        }
                    )
                }
            }

            PickerDialog.Neighbours -> NeighbourSheet(
                state = state,
                onDismiss = { dialog = null },
                onTake = { id, ticked ->
                    onTakeFromNeighbour(id, ticked)
                    dialog = null
                }
            )
        }
    }
}

/**
 * The draft outline's overlay id.
 *
 * A constant rather than the land's id: a land being created for the first time has
 * no id yet, and the overlay only needs it to tell one shape from another — there
 * is exactly one shape here.
 */
private const val DRAFT_SHAPE_ID = "draft"

/** Which of the picker's four asides is open, if any. */
private sealed interface PickerDialog {

    /** The legal note and the two sentences about what the map can and cannot do. */
    data object About : PickerDialog

    /** Coordinates typed straight off a certificate. */
    data object Coordinates : PickerDialog

    /** A bearing and a length measured out from the corner at [fromIndex]. */
    data class Bearing(val fromIndex: Int) : PickerDialog

    /** Corners copied from the parcel next door. */
    data object Neighbours : PickerDialog
}

/**
 * One of the four ways a mark can be placed without touching the map.
 *
 * A list rather than four call sites, because the same four appear twice — once
 * while nothing hangs and once beside the nudge pad — and they must not drift
 * apart between the two.
 */
private data class MarkSourceAction(
    val icon: ImageVector,
    @StringRes val label: Int,
    val enabled: Boolean,
    val busy: Boolean,
    val onClick: () -> Unit
)

/**
 * The four alternative sources, in the order they are worth trying: where the
 * phone is standing, what the certificate says, what the survey letter says, and
 * what the neighbour's record already holds.
 */
@Composable
private fun markSources(
    state: LandEditUiState,
    onFromFix: () -> Unit,
    onByNumbers: () -> Unit,
    onByBearing: (Int) -> Unit,
    onFromNeighbour: () -> Unit
): List<MarkSourceAction> {
    // Measured out from the corner the user has selected, else from the last one
    // drawn — which is the corner a survey letter's next line is measured from.
    val selected = state.selectedCornerNumber
    val bearingFrom: Int? = when {
        selected != null -> selected - 1
        state.draftBoundary.isNotEmpty() -> state.draftBoundary.lastIndex
        else -> null
    }

    return listOf(
        MarkSourceAction(
            icon = Icons.Outlined.GpsFixed,
            label = if (state.averagingFix) {
                R.string.corner_picker_averaging
            } else {
                R.string.corner_picker_from_fix
            },
            enabled = !state.averagingFix,
            busy = state.averagingFix,
            onClick = onFromFix
        ),
        MarkSourceAction(
            icon = Icons.Outlined.EditLocationAlt,
            label = R.string.corner_picker_by_numbers,
            enabled = true,
            busy = false,
            onClick = onByNumbers
        ),
        MarkSourceAction(
            icon = Icons.Outlined.Explore,
            label = R.string.corner_picker_by_bearing,
            // A bearing is measured from somewhere. With nothing drawn yet there is
            // no somewhere, and the dialog would have nothing to show its result
            // against.
            enabled = bearingFrom != null,
            busy = false,
            onClick = { bearingFrom?.let(onByBearing) }
        ),
        MarkSourceAction(
            icon = Icons.Outlined.ContentCopy,
            label = R.string.boundary_from_neighbour,
            enabled = true,
            busy = false,
            onClick = onFromNeighbour
        )
    )
}

/** [actions] laid out [columns] to a row, each icon carrying its own label. */
@Composable
private fun MarkSourceButtons(actions: List<MarkSourceAction>, columns: Int, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        actions.chunked(columns).forEach { row ->
            Row {
                row.forEach { action ->
                    val label = stringResource(action.label)
                    IconButton(onClick = action.onClick, enabled = action.enabled) {
                        if (action.busy) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .size(20.dp)
                                    .semantics { contentDescription = label },
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(action.icon, contentDescription = label)
                        }
                    }
                }
            }
        }
    }
}

/**
 * What is on screen while no mark hangs: what has been drawn so far, the four
 * alternative sources, and the one button that starts a corner.
 *
 * Undo, clear and delete appear only when there is something to undo, clear or
 * delete. A row of permanently greyed-out buttons was a row of map covered up for
 * nothing. There is no "use this boundary" button here any more — closing the
 * picker (back gesture, back button) commits the drawn shape back to the
 * boundary, so one step is removed between the user and their corners.
 */
@Composable
private fun IdleControls(
    state: LandEditUiState,
    sources: List<MarkSourceAction>,
    onPlaceMark: () -> Unit,
    onDeleteSelected: () -> Unit,
    onPhotoSelected: () -> Unit,
    onUndo: () -> Unit,
    onClear: () -> Unit
) {
    val corners = state.draftBoundary.size
    val busy = state.isCapturingCorner

    PickerCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                CornerReadout(state = state, corners = corners)
            }

            state.selectedCornerNumber?.let { number ->
                IconButton(onClick = onPhotoSelected, enabled = !busy) {
                    Icon(
                        Icons.Outlined.PhotoCamera,
                        contentDescription = stringResource(
                            R.string.corner_sheet_photo
                        ) + " $number"
                    )
                }
                IconButton(onClick = onDeleteSelected, enabled = !busy) {
                    Icon(
                        Icons.Outlined.Delete,
                        contentDescription = stringResource(
                            R.string.corner_picker_delete_selected,
                            number
                        )
                    )
                }
            }
            if (corners > 0) {
                IconButton(onClick = onUndo, enabled = !busy) {
                    Icon(
                        Icons.AutoMirrored.Filled.Undo,
                        contentDescription = stringResource(R.string.boundary_undo)
                    )
                }
                IconButton(onClick = onClear, enabled = !busy) {
                    Icon(
                        Icons.Outlined.DeleteSweep,
                        contentDescription = stringResource(R.string.boundary_clear)
                    )
                }
            }
        }

        MarkSourceButtons(actions = sources, columns = 4)

        Button(
            onClick = onPlaceMark,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(stringResource(R.string.corner_picker_place_mark))
        }
    }
}

/**
 * The confirm bar: what the mark reads, what using it would do, and the four ways
 * to move it before deciding.
 *
 * The placement line is the point of the whole two-stage business. "Insert between
 * 2 and 3" said *before* the button is pressed is a fact the user can act on;
 * the same sentence as a snackbar afterwards is an explanation of something that
 * has already happened to their record.
 */
@Composable
private fun MarkControls(
    state: LandEditUiState,
    mark: PendingMark,
    sources: List<MarkSourceAction>,
    onNudgeMark: (Double) -> Unit,
    onMarkStep: (Double) -> Unit,
    onUseMark: () -> Unit,
    onDiscardMark: () -> Unit
) {
    val placement = state.markPlacement
    val coordinates =
        if (state.dms) {
            GeoUtils.formatDMS(mark.point.latitude, mark.point.longitude)
        } else {
            GeoUtils.formatDecimal(mark.point.latitude, mark.point.longitude)
        }
    val spoken = stringResource(R.string.corner_picker_mark_a11y, coordinates)

    PickerCard {
        // Line 1: coordinates — compact monospace, announced live for TalkBack.
        Text(
            coordinates,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = spoken
            }
        )

        // Line 2: placement + accuracy on one row to save vertical space.
        // Only the accuracy that belongs to the original GPS reading is shown;
        // a nudged mark has no business quoting the receiver's accuracy.
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            PlacementLine(placement, compact = true)
            if (mark.source == MarkSource.GPS) {
                val accuracy = mark.point.accuracyM?.let {
                    stringResource(R.string.boundary_corner_accuracy, GeoUtils.formatAccuracy(it))
                }
                val samples = state.cornerSamples.takeIf { it > 0 }?.let {
                    pluralStringResource(R.plurals.edit_samples, it, it)
                }
                val reading = listOfNotNull(accuracy, samples).joinToString("  ")
                if (reading.isNotEmpty()) {
                    Text(
                        reading,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Line 3: compact nudge pad — a single horizontal row of five cells
        // (N, W, step, E, S) instead of a 3×3 grid. Saves ~80 dp of height.
        NudgePad(
            step = state.markStepM,
            onNudge = onNudgeMark,
            onStep = onMarkStep,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        )

        // Line 4: source buttons in a single horizontal row. Compact icons;
        // the buttons keep Material's 48dp touch target — no size override,
        // because a size on an IconButton clamps the whole button including
        // the hit area (the a11y audit, area 2).
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            sources.forEach { action ->
                val label = stringResource(action.label)
                IconButton(
                    onClick = action.onClick,
                    enabled = action.enabled
                ) {
                    if (action.busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp).semantics { contentDescription = label },
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(action.icon, contentDescription = label, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }

        // Line 5: Discard / Use this mark — side by side, compact.
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedButton(onClick = onDiscardMark, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.corner_picker_discard_mark))
            }
            Button(
                onClick = onUseMark,
                enabled = placement !is Placement.TooClose,
                modifier = Modifier.weight(1f)
            ) {
                Text(stringResource(R.string.corner_picker_use_mark))
            }
        }
    }
}

/** What using the mark would do to the ring, in one line. */
@Composable
private fun PlacementLine(placement: Placement?, compact: Boolean = false) {
    val refused = placement is Placement.TooClose
    val text = when (placement) {
        is Placement.Append ->
            stringResource(R.string.corner_picker_will_append, placement.number.toString())
        is Placement.Insert -> stringResource(
            R.string.corner_picker_will_insert,
            placement.at.toString(),
            (placement.at + 1).toString()
        )
        is Placement.TooClose ->
            stringResource(R.string.corner_picker_too_close, placement.nearCorner.toString())
        null -> return
    }

    Text(
        text,
        style = if (compact) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium,
        color = if (refused) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
    )
}

/**
 * Five cells in a single horizontal row: N, W, step, E, S.
 *
 * The step sits in the middle and cycles on a tap — 5 m, 1 m, 0.5 m,
 * 0.1 m. Compass directions rather than left/right: the arrows move the
 * mark north and east, which do not swap in a right-to-left layout.
 *
 * Compact horizontal layout (was 3×3 grid) to leave the map as much of
 * the screen as possible: the row is one cell tall rather than three.
 * The cells are 48dp — Material's touch-target minimum — which still fits
 * five across a 411dp window with room to spare (the a11y audit, area 2).
 */
@Composable
private fun NudgePad(step: Double, onNudge: (Double) -> Unit, onStep: (Double) -> Unit, modifier: Modifier = Modifier) {
    val steps = PendingMark.STEPS_M
    val next = steps[(steps.indexOf(step) + 1) % steps.size]
    val stepLabel = stringResource(R.string.corner_picker_step_value, formatStep(step))
    val stepSpoken = stringResource(R.string.corner_picker_nudge_step) + ": " + stepLabel

    Row(
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
    ) {
        NudgeButton(Icons.Default.North, R.string.corner_picker_nudge_north) { onNudge(0.0) }
        NudgeButton(Icons.Default.West, R.string.corner_picker_nudge_west) { onNudge(270.0) }
        TextButton(
            onClick = { onStep(next) },
            modifier = Modifier
                .size(NUDGE_CELL)
                .semantics { contentDescription = stepSpoken },
            contentPadding = PaddingValues(0.dp)
        ) {
            Text(stepLabel, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
        NudgeButton(Icons.Default.East, R.string.corner_picker_nudge_east) { onNudge(90.0) }
        NudgeButton(Icons.Default.South, R.string.corner_picker_nudge_south) { onNudge(180.0) }
    }
}

/** One cell of the nudge pad — 48dp, Material's touch-target minimum. */
@Composable
private fun NudgeButton(icon: ImageVector, @StringRes label: Int, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(NUDGE_CELL)) {
        Icon(icon, contentDescription = stringResource(label), modifier = Modifier.size(20.dp))
    }
}

/** One cell of the nudge pad: Material's minimum touch target, no smaller. */
private val NUDGE_CELL = 48.dp

/**
 * The card both control bars sit on.
 *
 * Shared so that the switch from "no mark" to "mark hanging" changes what is
 * written on the card and nothing about the card itself — a panel that also
 * changed shape, colour or position would read as a different screen arriving.
 */
@Composable
private fun PickerCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        shape = MaterialTheme.shapes.large,
        tonalElevation = 3.dp,
        shadowElevation = 4.dp
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            content = content
        )
    }
}

/**
 * One sentence the map is telling you, with a way to put it away.
 *
 * Dismissible rather than timed: it is shown once in the life of the install, and
 * a sentence that vanishes on its own while it is being read cannot be got back.
 */
@Composable
private fun PickerNotice(text: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        shape = MaterialTheme.shapes.small,
        tonalElevation = 2.dp
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp, top = 8.dp, bottom = 8.dp)
            )
            IconButton(onClick = onDismiss) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = stringResource(R.string.action_close)
                )
            }
        }
    }
}

/**
 * Where the background comes from, what a tapped corner does, and the legal note.
 *
 * Behind an icon because it is three paragraphs that do not change: read once,
 * and after that it is the ground underneath them that matters. It stays reachable
 * for the same reason it was written — someone deciding whether these coordinates
 * will stand up in an argument needs to be able to find the answer.
 */
@Composable
private fun AboutAccuracyDialog(onlineTiles: Boolean, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.corner_picker_about_accuracy)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.corner_picker_select_hint),
                    style = MaterialTheme.typography.bodySmall
                )
                if (onlineTiles) {
                    Text(
                        stringResource(R.string.corner_picker_online_map),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Text(
                    stringResource(R.string.legal_disclaimer),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        }
    )
}

/** Corner count and, once the ring closes, the area it encloses. */
@Composable
private fun CornerReadout(state: LandEditUiState, corners: Int) {
    if (corners == 0) return
    val unit = state.areaUnit

    Text(
        pluralStringResource(R.plurals.boundary_corners, corners, corners),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )

    val area = state.draftAreaSqm
    if (area != null) {
        Text(
            stringResource(R.string.boundary_area) + ": " +
                stringResource(unit.valueRes, AreaFormat.value(area, unit)),
            style = MaterialTheme.typography.bodyLarge
        )
    } else {
        val missing = 3 - corners
        Text(
            pluralStringResource(R.plurals.boundary_need_more, missing, missing),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * A nudge step as a number, without a unit.
 *
 * Whole metres print whole — "5 m", not "5.0 m" — and the reader's own decimal
 * separator is used, because this is prose on a button rather than a coordinate
 * anything will parse back.
 */
private fun formatStep(metres: Double): String {
    val locale = Localization.numberLocale()
    return if (metres >= 1.0) "%.0f".format(locale, metres) else "%.1f".format(locale, metres)
}
