package com.landpoint.app.ui.capture

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.landpoint.app.R
import com.landpoint.app.location.LocationData
import com.landpoint.app.ui.components.hasCameraPermission
import com.landpoint.app.ui.components.openAppSettings
import com.landpoint.app.ui.theme.LandPointText
import com.landpoint.app.ui.theme.Spacing
import kotlin.math.roundToInt

/**
 * The in-app patok viewfinder (Phase 9, ADR-004): CameraX preview with the
 * live fix printed over it, tap-to-focus, and a shutter that runs the capture
 * through the same [com.landpoint.app.data.PhotoStore] pipeline the intent
 * camera feeds.
 *
 * This screen owns only the viewfinder's lifecycle and the permission
 * conversation's Android half; every decision about the photo itself lives in
 * [PatokCaptureViewModel]. The intent path stays available in the editor as
 * the fallback for a refused permission or a device with no usable camera.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PatokCaptureScreen(
    onDone: (String) -> Unit,
    onCancel: () -> Unit,
    viewModel: PatokCaptureViewModel = viewModel(factory = PatokCaptureViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHost = remember { SnackbarHostState() }
    val context = LocalContext.current

    // The persisted photo is handed back to the editor the moment it exists;
    // the editor's saved-state handle is how a destination returns a result
    // here, the same channel the preview screen's save signal rides.
    LaunchedEffect(state.result) {
        state.result?.let(onDone)
    }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbarHost.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    // Report the gate's starting position once, then re-report every time the
    // app comes back to the front: a grant made in the system settings while
    // we were away is the one change no callback announces.
    LaunchedEffect(Unit) {
        viewModel.onScreenOpened(context.hasCameraPermission())
    }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val activity = context.findActivity()
        viewModel.onPermissionResult(
            granted = granted,
            shouldShowRationale = !granted &&
                activity?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == true
        )
    }
    // Fire the system dialog while the gate still says "never asked". On the
    // first composition this races [onScreenOpened]; launching with the
    // permission already held returns granted instantly, with no dialog.
    LaunchedEffect(state.permission) {
        if (state.permission == CapturePermissionStep.NEEDS_REQUEST) {
            launcher.launch(Manifest.permission.CAMERA)
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onScreenOpened(context.hasCameraPermission())
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHost) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.capture_title)) },
                navigationIcon = {
                    IconButton(onClick = onCancel) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.action_back)
                        )
                    }
                }
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when (state.permission) {
                CapturePermissionStep.CAN_OPEN -> {
                    // Read once, not per frame: a device does not grow a camera
                    // mid-session, and what it lacks is reported by the card.
                    val cameraPresent = remember { viewModel.camera.isAvailable() }
                    if (cameraPresent) {
                        Viewfinder(state, viewModel)
                    } else {
                        UnavailableCard(onCancel)
                    }
                }

                // The system dialog sits on top; behind it there is nothing to
                // bind yet — binding before the grant throws.
                CapturePermissionStep.NEEDS_REQUEST -> Unit

                CapturePermissionStep.RATIONALE -> RationaleDialog(
                    onGrant = { launcher.launch(Manifest.permission.CAMERA) },
                    onCancel = onCancel
                )

                CapturePermissionStep.BLOCKED -> BlockedCard(onCancel)
            }
        }
    }
}

/** The live preview, the overlay, the reticle, the focus ring and the shutter. */
@Composable
private fun Viewfinder(state: PatokCaptureUiState, viewModel: PatokCaptureViewModel) {
    val lifecycleOwner = LocalLifecycleOwner.current
    // The viewfinder unbinds on leave. Binding rides the destination's own
    // lifecycle too, but the camera is the one hardware block this app opens —
    // let it go the moment the screen does, not a frame later.
    DisposableEffect(lifecycleOwner) {
        onDispose { viewModel.camera.stop() }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            // PreviewView itself consumes no taps, so the whole feed reports
            // here. Coordinates are the view's own pixels, which is what both
            // the metering point factory and the focus ring expect.
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    viewModel.onViewfinderTap(offset.x, offset.y)
                }
            }
    ) {
        AndroidView(
            factory = { context ->
                PreviewView(context).also { viewModel.camera.start(it, lifecycleOwner) }
            },
            modifier = Modifier.fillMaxSize()
        )

        CaptureOverlay(
            fix = state.fix,
            dms = state.dms,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(Spacing.lg)
        )

        Reticle(modifier = Modifier.align(Alignment.Center))

        state.focus?.let { marker ->
            FocusRing(marker, modifier = Modifier.align(Alignment.TopStart))
        }

        Shutter(
            capturing = state.isCapturing,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(Spacing.xl),
            onShutter = viewModel::onShutter
        )
    }
}

/**
 * The fix readout the user is aiming with. White ink on the feed's own chrome
 * would fight the scene — the chip is the app's raised-surface treatment, so
 * the numbers stay as legible outdoors as the rest of the app's readouts.
 */
@Composable
private fun CaptureOverlay(fix: LocationData?, dms: Boolean, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.9f),
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
            val current = fix
            if (current == null) {
                Text(
                    stringResource(R.string.compass_waiting),
                    style = MaterialTheme.typography.labelLarge
                )
            } else {
                LandPointText.Coordinate(
                    overlayCoordinateText(current.latitude, current.longitude, dms)
                )
                current.accuracy?.let { accuracy ->
                    Text(
                        // The same rounding the stamp prints — the overlay
                        // must never promise a figure the photo will not carry.
                        stringResource(R.string.value_accuracy, accuracy.roundToInt()),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}

/**
 * The target the coordinate line belongs to.
 *
 * White, not a theme role: the background here is the scene being photographed
 * and can be anything, so the reticle — like every camera's chrome — draws in
 * a color that reads on both a dark field and a bright sky.
 */
@Composable
private fun Reticle(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(120.dp)) {
        val center = center
        val radius = size.minDimension / 2f
        val ring = Stroke(width = 2.dp.toPx())
        drawCircle(color = Color.White.copy(alpha = 0.85f), radius = radius * 0.55f, style = ring)
        // Four ticks crossing the ring, so the aim point reads at a glance.
        listOf(
            center to center.copy(x = center.x - radius),
            center to center.copy(x = center.x + radius),
            center to center.copy(y = center.y - radius),
            center to center.copy(y = center.y + radius)
        ).forEach { (from, to) ->
            drawLine(color = Color.White.copy(alpha = 0.85f), start = from, end = to, strokeWidth = 1.5.dp.toPx())
        }
        drawCircle(color = Color.White, radius = 3.dp.toPx() / 2, center = center)
    }
}

/** The brief ring that answers a tap-to-focus at the point that was tapped. */
@Composable
private fun FocusRing(marker: FocusMarker, modifier: Modifier = Modifier) {
    val ringSize = 48.dp
    val half = with(LocalDensity.current) { ringSize.toPx() / 2f }
    Canvas(
        modifier = modifier
            .offset { IntOffset((marker.x - half).roundToInt(), (marker.y - half).roundToInt()) }
            .size(ringSize)
    ) {
        drawCircle(
            color = Color.White.copy(alpha = 0.9f),
            radius = size.minDimension / 2f - 3.dp.toPx(),
            style = Stroke(width = 2.dp.toPx())
        )
    }
}

/**
 * The shutter, plain white like the reticle — the one control whose color
 * convention every camera app has trained into users.
 */
@Composable
private fun Shutter(capturing: Boolean, modifier: Modifier = Modifier, onShutter: () -> Unit) {
    FilledIconButton(
        onClick = onShutter,
        enabled = !capturing,
        shape = CircleShape,
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = Color.White.copy(alpha = if (capturing) 0.4f else 0.92f),
            contentColor = Color.Black
        ),
        modifier = modifier
            .size(72.dp)
            .clip(CircleShape)
    ) {
        Icon(
            Icons.Outlined.Circle,
            contentDescription = stringResource(R.string.capture_title),
            modifier = Modifier.size(44.dp)
        )
    }
}

/** Why the permission is wanted, with the one action that can still help. */
@Composable
private fun RationaleDialog(onGrant: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.capture_permission_title)) },
        text = { Text(stringResource(R.string.capture_permission_body)) },
        confirmButton = {
            Button(onClick = onGrant) {
                Text(stringResource(R.string.permission_grant))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

/** The gate Android has closed; only its settings page opens it again. */
@Composable
private fun BlockedCard(onCancel: () -> Unit) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.lg, Alignment.CenterVertically)
    ) {
        Text(
            stringResource(R.string.permission_camera_blocked_body),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center
        )
        Button(onClick = { openAppSettings(context) }) {
            Text(stringResource(R.string.permission_open_settings))
        }
        TextButton(onClick = onCancel) {
            Text(stringResource(R.string.action_back))
        }
    }
}

/** A device with no camera at all: say so, and point at the intent fallback. */
@Composable
private fun UnavailableCard(onCancel: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.lg, Alignment.CenterVertically)
    ) {
        Text(
            stringResource(R.string.capture_unavailable),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center
        )
        Button(onClick = onCancel) {
            Text(stringResource(R.string.action_back))
        }
    }
}

// The Activity is not LocalContext here — the theme wraps it to switch language
// — so unwrap until it turns up. Null where there is none, as in a preview.
// Duplicated from CameraPermission.kt rather than shared because that file's
// copy is private on purpose: the two read in isolation.
private fun Context.findActivity(): Activity? {
    var context: Context? = this
    while (context is ContextWrapper) {
        if (context is Activity) return context
        context = context.baseContext
    }
    return null
}
