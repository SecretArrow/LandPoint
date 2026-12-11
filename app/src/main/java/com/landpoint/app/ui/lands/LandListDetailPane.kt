package com.landpoint.app.ui.lands

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Landscape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.landpoint.app.R
import com.landpoint.app.ui.compass.CompassScreen
import com.landpoint.app.ui.detail.LandDetailScreen
import com.landpoint.app.ui.edit.LandEditScreen
import com.landpoint.app.ui.navigation.Routes

/**
 * The pane's own "nothing chosen" destination.
 *
 * Private, and never handed to the app's own NavController: it exists so the pane
 * has something to show before a choice is made, and so closing a record has
 * somewhere to go back to.
 */
private const val NOTHING_CHOSEN = "pane_nothing_chosen"

/**
 * SavedStateHandle key: the preview screen asked the editor to save its draft.
 *
 * The same key the app-level graph uses for the same hand-off (see
 * LandPointNavHost), held here too because the editor that listens for it now
 * lives in this pane's own graph when the window is wide.
 */
private const val PREVIEW_SAVE_KEY = "preview_save"

/**
 * Share of the width the list keeps.
 *
 * The record is the thing being read — a map, an area, a column of coordinates —
 * so it takes the larger half; the list only has to stay wide enough for a name
 * and a distance on one line.
 */
private const val LIST_SHARE = 0.4f

/**
 * The land list with the chosen record beside it, for a window wide enough.
 *
 * On a phone held upright, opening a record replaces the list, and going back
 * brings it again — which is the right trade when there is one column of room. On
 * a tablet, or a phone on its side, that same navigation throws away most of the
 * screen to show one record, and every glance from one plot to the next becomes
 * open, read, back, open.
 *
 * The pane runs a navigation host of its own rather than holding the chosen id in
 * a piece of state. Not for tidiness: [LandDetailScreen]'s ViewModel reads the
 * land id out of its navigation entry, so a navigation entry is what it has to be
 * given. It pays for itself twice over — the choice survives rotation and process
 * death, and the system back button closes the record before it will leave the
 * tab.
 *
 * What runs inside the pane is decided by the caller ([LandPointNavHost]) through
 * [inPaneJobs]: the record's detail, the editor that edits it and the compass
 * that points at it all fit the pane's column and belong to the chosen record, so
 * on a wide window they replace the record in the pane and the list keeps its
 * place beside them — edit a plot, Save, edit the next, without the list leaving
 * and returning between each. The boundary viewer and the preview of an unsaved
 * draft are map surfaces that want every pixel the window has (the shape screen
 * says so in its own KDoc), and the preview's hand-back to the editor is wired
 * through the app's back stack, so all three of those stay full-screen jobs on
 * the app's own NavController — on a tablet too, as a deliberate exception
 * rather than an oversight: a map laid out across a pane's 60% half would have
 * to be re-composed to answer the same question the whole window answers at once.
 */
@Composable
fun LandListDetailPane(
    onNewLand: () -> Unit,
    onEdit: (String) -> Unit,
    onCompass: (String) -> Unit,
    onShape: (String) -> Unit,
    onAgreement: (String) -> Unit,
    onPreview: () -> Unit = {},
    modifier: Modifier = Modifier,
    inPaneJobs: Boolean = true
) {
    val paneNav = rememberNavController()
    val landIdArg = listOf(navArgument(Routes.ARG_LAND_ID) { type = NavType.StringType })

    Row(modifier = modifier.fillMaxSize()) {
        Box(modifier = Modifier.weight(LIST_SHARE)) {
            LandListScreen(
                onOpenLand = { id -> paneNav.showInPane(Routes.detail(id)) },
                onNewLand = onNewLand
            )
        }

        VerticalDivider()

        NavHost(
            navController = paneNav,
            startDestination = NOTHING_CHOSEN,
            modifier = Modifier.weight(1f - LIST_SHARE)
        ) {
            composable(NOTHING_CHOSEN) { NothingChosen() }

            composable(Routes.DETAIL, arguments = landIdArg) {
                LandDetailScreen(
                    // The arrow does not go back anywhere here — the list never
                    // left. It closes the record and leaves the pane empty.
                    onBack = { paneNav.popBackStack() },
                    onEdit = onEdit,
                    onCompass = onCompass,
                    onShape = onShape,
                    onAgreement = onAgreement
                )
            }

            if (inPaneJobs) {
                composable(Routes.EDIT, arguments = landIdArg) { entry ->
                    val previewSave by entry.savedStateHandle
                        .getStateFlow(PREVIEW_SAVE_KEY, false)
                        .collectAsState()
                    LandEditScreen(
                        // Saving from the pane leaves the record it produced on
                        // show beside the list, where a wide window can keep it:
                        // the editor closes over its own result rather than over
                        // the app's back stack.
                        onDone = { paneNav.showInPane(Routes.detail(it)) },
                        // The X on a form is a close, not a leave: the list never
                        // went anywhere, so the pane goes back to the record it
                        // was editing — or the placeholder, if the editor was the
                        // first thing the pane showed.
                        onCancel = { paneNav.popBackStack() },
                        onPreview = onPreview,
                        previewSaveSignal = previewSave,
                        onPreviewSaveConsumed = {
                            entry.savedStateHandle[PREVIEW_SAVE_KEY] = false
                        }
                    )
                }

                composable(Routes.COMPASS, arguments = landIdArg) {
                    CompassScreen(onBack = { paneNav.popBackStack() })
                }
            }
        }
    }
}

/**
 * Shows one record, replacing whatever was on show.
 *
 * Popping back to the placeholder first is what keeps the pane's back stack two
 * entries deep at most, so Back always means "close this record" rather than
 * walking backwards through every plot that has been glanced at. It also ends the
 * previous record's ViewModel, which is what stops a screenful of maps quietly
 * accumulating tile threads.
 *
 * The same routing serves the pane's other jobs: opening a record over the
 * editor's result, or the record a save just produced, is one replacement rather
 * than a stack — the pane is a window onto the chosen land, not a history of it.
 */
private fun NavHostController.showInPane(route: String) {
    navigate(route) {
        popUpTo(NOTHING_CHOSEN)
        launchSingleTop = true
    }
}

/** The pane before a choice has been made: says what the empty half is for. */
@Composable
private fun NothingChosen() {
    Surface(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(horizontal = 32.dp, vertical = 40.dp)
            ) {
                Icon(
                    Icons.Outlined.Landscape,
                    contentDescription = null,
                    modifier = Modifier.size(64.dp),
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                )
                Text(
                    stringResource(R.string.pane_nothing_chosen_title),
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center
                )
                Text(
                    stringResource(R.string.pane_nothing_chosen_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
