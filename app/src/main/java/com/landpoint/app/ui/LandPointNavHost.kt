package com.landpoint.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Landscape
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.FabPosition
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.landpoint.app.R
import com.landpoint.app.ui.agreement.AgreementSketchScreen
import com.landpoint.app.ui.capture.PatokCaptureScreen
import com.landpoint.app.ui.compass.CompassScreen
import com.landpoint.app.ui.components.AddSpeedDial
import com.landpoint.app.ui.detail.LandDetailScreen
import com.landpoint.app.ui.edit.LandEditScreen
import com.landpoint.app.ui.gallery.ComponentGalleryScreen
import com.landpoint.app.ui.help.HelpCenterScreen
import com.landpoint.app.ui.home.ParcelsHeader
import com.landpoint.app.ui.lands.LandListDetailPane
import com.landpoint.app.ui.lands.LandListScreen
import com.landpoint.app.ui.map.MapScreen
import com.landpoint.app.ui.navigation.DebugRoutes
import com.landpoint.app.ui.navigation.Routes
import com.landpoint.app.ui.offline.OfflineMapsScreen
import com.landpoint.app.ui.owners.OwnerDetailScreen
import com.landpoint.app.ui.owners.OwnerFormScreen
import com.landpoint.app.ui.owners.OwnerListDetailPane
import com.landpoint.app.ui.owners.OwnerListScreen
import com.landpoint.app.ui.preview.LandPreviewScreen
import com.landpoint.app.ui.reports.ReportsScreen
import com.landpoint.app.ui.settings.RecentlyDeletedScreen
import com.landpoint.app.ui.settings.SettingsScreen
import com.landpoint.app.ui.shape.LandShapeScreen
import com.landpoint.app.ui.theme.Spacing
import com.landpoint.app.ui.tools.ToolsScreen

/** SavedStateHandle key: preview asked the editor to save its draft. */
private const val PREVIEW_SAVE_KEY = "preview_save"

/** SavedStateHandle key: the in-app capture screen stored a photo at this path. */
private const val CAPTURE_PHOTO_KEY = "capture_photo"

/**
 * The four places a user comes back to (ADR-002: Map / Parcels / Tools /
 * Settings). Everything else — a land's detail, the editor, the owners book,
 * the reports desk — is work with an end, so it takes the whole screen and the
 * bar steps out of the way.
 */
private enum class Tab(val route: String, val icon: ImageVector, @StringRes val labelRes: Int) {
    MAP(Routes.MAP, Icons.Default.Map, R.string.nav_map),
    PARCELS(Routes.LIST, Icons.Outlined.Landscape, R.string.nav_parcels),
    TOOLS(Routes.TOOLS, Icons.Outlined.Build, R.string.nav_tools),
    SETTINGS(Routes.SETTINGS, Icons.Outlined.Settings, R.string.nav_settings)
}

@Composable
fun LandPointNavHost(openAddOnStart: Boolean = false) {
    val navController = rememberNavController()

    // The home-screen widget's tap-to-add (Phase 10). Arrives as an intent
    // extra MainActivity read before composition, and is honoured once, here,
    // after the graph has its start destination: the editor opens on top of
    // the records list the way the speed-dial would have opened it. A first
    // run never sees this — the host only composes once onboarding is done —
    // and the app lock stands in front of it, because the host composes
    // inside the gate.
    LaunchedEffect(openAddOnStart) {
        if (openAddOnStart) navController.navigate(Routes.NEW)
    }

    val currentRoute = navController.currentBackStackEntryAsState()
        .value?.destination?.route
    val onTab = Tab.entries.any { it.route == currentRoute }
    // The Add speed-dial belongs to the Parcels tab alone (owner request,
    // 2026-12-24): adding a parcel is a list-and-map-of-parcels action, and on
    // the other tabs the dial only covered content the screen never asked for.
    val onParcelsTab = currentRoute == Routes.LIST

    // Width decides where the destinations live and whether a record can sit
    // beside the list; see WindowLayout for the two thresholds and why they
    // differ. Read once here so the bar, the rail and the graph cannot disagree.
    val widthDp = windowWidthDp()
    val rail = onTab && WindowLayout.railInsteadOfBottomBar(widthDp)
    val barAtBottom = onTab && !rail

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        // The Add speed-dial is the one Add entry on the Parcels tab (ADR-002,
        // DESIGN_SYSTEM.md §6.1, as amended 2026-12-24): docked bottom-end — the
        // thumb's corner — and shown nowhere else, so Map, Tools and Settings
        // keep their full canvas. The other screens that still add records
        // (owners) carry their own FAB on their own pushed screen.
        floatingActionButtonPosition = FabPosition.End,
        floatingActionButton = {
            if (barAtBottom && onParcelsTab) {
                // Keyed on the route so an expanded dial collapses when the
                // user switches tab: the dial lives in this app-level Scaffold
                // and its expanded state would otherwise follow the user onto
                // a screen that never opened it, where its open rows sit on
                // top of that screen's content and swallow taps meant for it
                // (observed on a 320x640 emulator: Settings' backup button
                // under the dial's close button, CI e2e 2026-12-12).
                key(currentRoute) {
                    AddSpeedDial(onAdd = { navController.navigate(Routes.NEW) })
                }
            }
        },
        bottomBar = {
            if (barAtBottom) {
                NavigationBar {
                    Tab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = tab.route == currentRoute,
                            onClick = { navController.switchTab(tab.route) },
                            icon = { Icon(tab.icon, contentDescription = null) },
                            // Labelled, not icon-only: words do not have to be
                            // guessed at, and four labels leave the centre slot
                            // for the speed-dial above.
                            label = { Text(stringResource(tab.labelRes)) }
                        )
                    }
                }
            }
        }
    ) { padding ->
        Row(
            // Only the bottom edge is reserved, and only while the bar is
            // showing. A full-screen map should still reach every edge of the
            // glass — and with a rail there is no bottom bar to make room for.
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = if (barAtBottom) padding.calculateBottomPadding() else 0.dp)
        ) {
            // Sideways there is room to spare and downwards there is not, which
            // is what a phone on its side is. The four destinations move into
            // the margin and give the screen its height back. The rail carries
            // its own inset on the side it sits, the same way the bar did.
            if (rail) {
                // Told to fill the height rather than trusting it to: this
                // Column aligns its children to the top, and a rail the height
                // of its four items would leave the rest of that column bare.
                Column(modifier = Modifier.fillMaxHeight()) {
                    NavigationRail(modifier = Modifier.weight(1f)) {
                        Tab.entries.forEach { tab ->
                            NavigationRailItem(
                                selected = tab.route == currentRoute,
                                onClick = { navController.switchTab(tab.route) },
                                icon = { Icon(tab.icon, contentDescription = null) },
                                label = { Text(stringResource(tab.labelRes)) }
                            )
                        }
                    }
                    // ADR-002: "the Add speed-dial docks at the bottom of the
                    // rail" — the same entry, same behaviour, just parked where
                    // a tablet's thumb is not. Icon-only entries here: labelled
                    // pills would widen the whole side column and squeeze the
                    // content beside it (AddSpeedDial explains the trade).
                    // Parcels-tab only, like its bottom-bar sibling above.
                    // Keyed on the route for the same reason as the bottom-bar
                    // dial above: an expanded dial must not survive a switch.
                    if (onParcelsTab) {
                        key(currentRoute) {
                            AddSpeedDial(
                                onAdd = { navController.navigate(Routes.NEW) },
                                iconOnly = true,
                                modifier = Modifier
                                    .padding(bottom = Spacing.fab)
                                    .navigationBarsPadding()
                            )
                        }
                    }
                }
            }

            LandPointGraph(
                navController = navController,
                listBesideDetail = WindowLayout.listBesideDetail(widthDp),
                jobsInPane = WindowLayout.jobInDetailPane(widthDp),
                modifier = Modifier.weight(1f)
            )
        }
    }
}

/**
 * Tab switching, the standard way.
 *
 * `saveState`/`restoreState` are what keep the land list's scroll position when
 * a user glances at the map and comes back, and `launchSingleTop` stops the back
 * stack growing by one entry every time a tab is tapped.
 */
private fun NavHostController.switchTab(route: String) {
    navigate(route) {
        popUpTo(graph.startDestinationId) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
private fun LandPointGraph(
    navController: NavHostController,
    listBesideDetail: Boolean,
    jobsInPane: Boolean,
    modifier: Modifier = Modifier
) {
    val landIdArg = listOf(navArgument(Routes.ARG_LAND_ID) { type = NavType.StringType })
    val ownerIdArg = listOf(navArgument(Routes.ARG_OWNER_ID) { type = NavType.StringType })

    NavHost(
        navController = navController,
        // The Parcels tab opens the app: it absorbed the old Home dashboard as
        // its header (ADR-002), so what a user lands on is what Home used to
        // say — what this phone holds — with the full list right beneath it.
        startDestination = Routes.LIST,
        modifier = modifier
    ) {
        composable(Routes.LIST) {
            // Same list either way; on a wide window it keeps the chosen record
            // beside it instead of handing the screen over to it. A record opened
            // from the map tab still takes the whole window: the map is a screen
            // in its own right, not a second index of the same list. The header
            // (the old Home content) rides only the phone-shaped list: in the
            // two-pane layout the list column is already narrow, and the pane's
            // own summary row carries the counts. The record's own jobs — the
            // editor, the compass — are decided separately by
            // WindowLayout.jobInDetailPane and stay in the pane when there is
            // room for them there.
            if (listBesideDetail) {
                LandListDetailPane(
                    onNewLand = { navController.navigate(Routes.NEW) },
                    onEdit = { id -> navController.navigate(Routes.edit(id)) },
                    onCompass = { id -> navController.navigate(Routes.compass(id)) },
                    onShape = { id -> navController.navigate(Routes.shape(id)) },
                    onAgreement = { id -> navController.navigate(Routes.agreement(id)) },
                    onPreview = { navController.navigate(Routes.PREVIEW) },
                    inPaneJobs = jobsInPane
                )
            } else {
                LandListScreen(
                    onOpenLand = { id -> navController.navigate(Routes.detail(id)) },
                    onNewLand = { navController.navigate(Routes.NEW) },
                    headerContent = {
                        ParcelsHeader(
                            onOpenOwners = { navController.navigate(Routes.OWNERS) },
                            onOpenReports = { navController.navigate(Routes.REPORTS) }
                        )
                    }
                )
            }
        }

        composable(Routes.MAP) {
            MapScreen(
                onOpenLand = { id -> navController.navigate(Routes.detail(id)) },
                onOpenOfflineMaps = { navController.navigate(Routes.OFFLINE) }
            )
        }

        composable(Routes.TOOLS) {
            ToolsScreen(
                onOpenReports = { navController.navigate(Routes.REPORTS) },
                onOpenSettings = { navController.switchTab(Routes.SETTINGS) },
                onOpenOfflineMaps = { navController.navigate(Routes.OFFLINE) },
                onOpenHelp = { navController.navigate(Routes.HELP) },
                onOpenOwners = { navController.navigate(Routes.OWNERS) }
            )
        }

        // Demoted from a tab by ADR-002; reached from the Tools grid and the
        // Parcels header's owners stat. Pushed, so it gets a way back.
        composable(Routes.OWNERS) {
            // Same list either way; on a wide window it keeps the chosen owner
            // beside it instead of handing the screen over to it — the pattern
            // the Parcels route above established. The list's own way back
            // (pushed screen, not a tab) still leaves the whole screen; the
            // record's back closes within the pane. Adding, editing and a land
            // opened from an owner are work with an end: full-screen either way.
            if (listBesideDetail) {
                OwnerListDetailPane(
                    onNewOwner = { navController.navigate(Routes.OWNER_NEW) },
                    onBack = { navController.popBackStack() },
                    onEdit = { id -> navController.navigate(Routes.ownerEdit(id)) },
                    onOpenLand = { id -> navController.navigate(Routes.detail(id)) }
                )
            } else {
                OwnerListScreen(
                    onOpenOwner = { id -> navController.navigate(Routes.ownerDetail(id)) },
                    onNewOwner = { navController.navigate(Routes.OWNER_NEW) },
                    onBack = { navController.popBackStack() }
                )
            }
        }

        // Demoted from a tab by ADR-002; the Tools grid's Reports card, the
        // Parcels header and Settings' backup pointer land here (ADR-013).
        // Pushed, so it gets a way back.
        composable(Routes.REPORTS) {
            ReportsScreen(
                onOpenSettings = { navController.switchTab(Routes.SETTINGS) },
                onBack = { navController.popBackStack() }
            )
        }

        composable(Routes.SETTINGS) {
            SettingsScreen(
                onOpenOfflineMaps = { navController.navigate(Routes.OFFLINE) },
                onOpenRecentlyDeleted = { navController.navigate(Routes.RECENTLY_DELETED) },
                onOpenHelp = { navController.navigate(Routes.HELP) },
                onOpenReports = { navController.navigate(Routes.REPORTS) },
                // Debug builds only: the gallery entry point rides on the same
                // gate as the route registration below, so release never gets
                // either half of the pair.
                onOpenGallery = if (Routes.GALLERY in DebugRoutes.active) {
                    { navController.navigate(Routes.GALLERY) }
                } else {
                    null
                }
            )
        }

        composable(Routes.OFFLINE) {
            OfflineMapsScreen(onBack = { navController.popBackStack() })
        }

        composable(Routes.RECENTLY_DELETED) {
            RecentlyDeletedScreen(onBack = { navController.popBackStack() })
        }

        composable(Routes.HELP) {
            HelpCenterScreen(onBack = { navController.popBackStack() })
        }

        // Debug-only developer tooling (docs/IMPLEMENTATION_PLAN.md, Phase 2).
        // The destination is registered only when the build exposes it, so the
        // release navigation graph never contains the gallery at all — there is
        // nothing to reach and nothing to deep-link into.
        if (Routes.GALLERY in DebugRoutes.active) {
            composable(Routes.GALLERY) {
                ComponentGalleryScreen(onBack = { navController.popBackStack() })
            }
        }

        composable(Routes.OWNER_DETAIL, arguments = ownerIdArg) {
            OwnerDetailScreen(
                onBack = { navController.popBackStack() },
                onEdit = { id -> navController.navigate(Routes.ownerEdit(id)) },
                onOpenLand = { id -> navController.navigate(Routes.detail(id)) }
            )
        }

        composable(Routes.OWNER_NEW) {
            OwnerFormScreen(
                ownerId = null,
                onDone = { navController.popBackStack() },
                onCancel = { navController.popBackStack() }
            )
        }

        composable(Routes.OWNER_EDIT, arguments = ownerIdArg) {
            OwnerFormScreen(
                ownerId = it.arguments?.getString(Routes.ARG_OWNER_ID),
                onDone = { navController.popBackStack() },
                onCancel = { navController.popBackStack() }
            )
        }

        composable(Routes.NEW) { entry ->
            // Set by the preview screen when its Save button is pressed: the
            // draft still belongs to this editor, so saving happens back here.
            val previewSave by entry.savedStateHandle
                .getStateFlow(PREVIEW_SAVE_KEY, false)
                .collectAsState()
            // Set by the capture screen once its photo is persisted: the photo
            // belongs to this editor's draft, so attaching happens back here.
            val capturePath by entry.savedStateHandle
                .getStateFlow(CAPTURE_PHOTO_KEY, "")
                .collectAsState()
            LandEditScreen(
                // Replace the editor with the saved record so Back lands on the list.
                onDone = { id ->
                    navController.navigate(Routes.detail(id)) {
                        popUpTo(Routes.NEW) { inclusive = true }
                    }
                },
                onCancel = { navController.popBackStack() },
                onPreview = { navController.navigate(Routes.PREVIEW) },
                previewSaveSignal = previewSave,
                onPreviewSaveConsumed = {
                    entry.savedStateHandle[PREVIEW_SAVE_KEY] = false
                },
                onCapture = { navController.navigate(Routes.CAPTURE) },
                capturePhotoPath = capturePath.ifEmpty { null },
                onCaptureConsumed = {
                    entry.savedStateHandle[CAPTURE_PHOTO_KEY] = ""
                }
            )
        }

        composable(Routes.PREVIEW) {
            LandPreviewScreen(
                onBackToEdit = { navController.popBackStack() },
                onSave = {
                    navController.previousBackStackEntry
                        ?.savedStateHandle
                        ?.set(PREVIEW_SAVE_KEY, true)
                    navController.popBackStack()
                },
                onDiscard = {
                    // Back to the editor first — it owns the confirm-and-exit —
                    // then out to the list.
                    navController.popBackStack()
                }
            )
        }

        composable(Routes.DETAIL, arguments = landIdArg) {
            LandDetailScreen(
                onBack = { navController.popBackStack() },
                onEdit = { id -> navController.navigate(Routes.edit(id)) },
                onCompass = { id -> navController.navigate(Routes.compass(id)) },
                onShape = { id -> navController.navigate(Routes.shape(id)) },
                onAgreement = { id -> navController.navigate(Routes.agreement(id)) }
            )
        }

        composable(Routes.EDIT, arguments = landIdArg) { entry ->
            val previewSave by entry.savedStateHandle
                .getStateFlow(PREVIEW_SAVE_KEY, false)
                .collectAsState()
            val capturePath by entry.savedStateHandle
                .getStateFlow(CAPTURE_PHOTO_KEY, "")
                .collectAsState()
            LandEditScreen(
                onDone = { navController.popBackStack() },
                onCancel = { navController.popBackStack() },
                onPreview = { navController.navigate(Routes.PREVIEW) },
                previewSaveSignal = previewSave,
                onPreviewSaveConsumed = {
                    entry.savedStateHandle[PREVIEW_SAVE_KEY] = false
                },
                onCapture = { navController.navigate(Routes.CAPTURE) },
                capturePhotoPath = capturePath.ifEmpty { null },
                onCaptureConsumed = {
                    entry.savedStateHandle[CAPTURE_PHOTO_KEY] = ""
                }
            )
        }

        // The in-app viewfinder (Phase 9). Pushed from the editor's photo
        // section; it returns through the saved-state handle above.
        composable(Routes.CAPTURE) {
            PatokCaptureScreen(
                onDone = { path ->
                    navController.previousBackStackEntry
                        ?.savedStateHandle
                        ?.set(CAPTURE_PHOTO_KEY, path)
                    navController.popBackStack()
                },
                onCancel = { navController.popBackStack() }
            )
        }

        composable(Routes.COMPASS, arguments = landIdArg) {
            CompassScreen(onBack = { navController.popBackStack() })
        }

        composable(Routes.SHAPE, arguments = landIdArg) {
            LandShapeScreen(
                onBack = { navController.popBackStack() },
                onEdit = { id -> navController.navigate(Routes.edit(id)) }
            )
        }

        composable(Routes.AGREEMENT, arguments = landIdArg) {
            AgreementSketchScreen(onBack = { navController.popBackStack() })
        }
    }
}
