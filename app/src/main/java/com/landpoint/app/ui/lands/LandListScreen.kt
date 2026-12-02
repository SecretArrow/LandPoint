package com.landpoint.app.ui.lands

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.landpoint.app.R
import com.landpoint.app.data.SettingsRepository
import com.landpoint.app.ui.components.LandCard
import com.landpoint.app.ui.components.LocationPermissionCard
import com.landpoint.app.ui.components.rememberLocationPermission
import com.landpoint.app.ui.theme.Spacing
import com.landpoint.app.util.AreaFormat
import com.landpoint.app.util.ShareUtils

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LandListScreen(
    onOpenLand: (String) -> Unit,
    onNewLand: () -> Unit,
    /**
     * The Parcels tab's summary header (the old Home dashboard), rendered as
     * the first scrolling row of the list so it leaves with the scroll. Null
     * keeps the list bare — the two-pane layout does that, where a header
     * would eat the narrow column the list already shares. Skipped whenever a
     * search query filters the list: the no-matches and summary rows are the
     * right words then, not the dashboard.
     */
    headerContent: (@Composable () -> Unit)? = null,
    viewModel: LandListViewModel = viewModel(factory = LandListViewModel.Factory)
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val deletedLand by viewModel.deletedLand.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val permission = rememberLocationPermission(onGranted = { viewModel.refreshLocation() })

    var showSearch by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showExportMenu by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    val snackbarHost = remember { SnackbarHostState() }
    val searchFocus = remember { FocusRequester() }
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()

    val exportCsv = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri -> uri?.let(viewModel::exportSelectedCsv) }

    val exportPdf = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri -> uri?.let(viewModel::exportSelectedPdf) }

    val exportGpx = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/gpx+xml")
    ) { uri -> uri?.let(viewModel::exportSelectedGpx) }

    val exportKml = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.google-earth.kml+xml")
    ) { uri -> uri?.let(viewModel::exportSelectedKml) }

    val exportKmz = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.google-earth.kmz")
    ) { uri -> uri?.let(viewModel::exportSelectedKmz) }

    // Opening the field without the caret in it would mean two taps to type one
    // query.
    LaunchedEffect(showSearch) {
        if (showSearch) searchFocus.requestFocus()
    }

    val undoLabel = stringResource(R.string.land_undo_delete)
    // The custom accessibility action that stands in for the swipe gesture
    // (see the LandCard call below) reuses the standard delete label.
    val deleteLabel = stringResource(R.string.action_delete)

    // Declared BEFORE the message-driven snackbar below on purpose. When Undo is
    // tapped, `undoDelete()` clears `deletedLand` AND sets `state.message` to
    // "Delete undone" in the same recomposition. Both effects fire. If this one
    // ran second it would dismiss the "Delete undone" snackbar the other one
    // just launched — the user would never see the confirmation. Running first,
    // `currentSnackbarData` is still null (the previous snackbar already
    // returned `ActionPerformed`), so the dismiss is a no-op and the
    // confirmation snackbar is free to show.
    //
    // The ViewModel clears `deletedLand` at the spec's ~8-second mark (or the
    // moment Undo is tapped); dismissing here keeps the visible offer honest —
    // once `deletedLand` is null, there is nothing left to undo, so the snackbar
    // should not still be offering it. Material 3's `SnackbarDuration.Long` is
    // ~10 s, so this is what brings it down to the §4.7 ~8-second window.
    LaunchedEffect(deletedLand) {
        if (deletedLand == null) {
            snackbarHost.currentSnackbarData?.dismiss()
        }
    }

    LaunchedEffect(state.message) {
        val text = state.message ?: return@LaunchedEffect
        // Read once, now: by the time the snackbar is dismissed the window may
        // have closed, and offering Undo then would be a button that does nothing.
        val undoable = state.canUndoDelete
        // Consume only AFTER the snackbar has been shown and dismissed. This used
        // to consume first, and the order was the whole bug: consuming clears
        // state.message, the next frame re-keys this effect, the re-key cancels
        // the showSnackbar caller mid-display, and cancelling the caller is what
        // SnackbarHostState.showSnackbar's finally treats as "take the snackbar
        // away" (it resets currentSnackbarData to null) — so a delete confirmed on
        // the detail screen announced itself here for a single frame, or never.
        // The e2e run of 2026-11-18 caught exactly that: the list stood there
        // with no "Parcel deleted" snackbar at all. With the consume after the
        // show, the key holds for the snackbar's whole life and the effect only
        // re-arms once the offer is done.
        val result = snackbarHost.showSnackbar(
            message = text,
            actionLabel = if (undoable) undoLabel else null,
            // Long is ~10 s; the LaunchedEffect above on `deletedLand` dismisses
            // it at the 8-second spec mark so the offer lines up with §4.7.
            duration = SnackbarDuration.Long
        )
        viewModel.consumeMessage()
        if (result == SnackbarResult.ActionPerformed) viewModel.undoDelete()
    }

    // Leaving selection mode is what the back gesture should do first, rather
    // than dropping the user out of the screen with a selection still ticked.
    BackHandler(enabled = state.isSelecting) { viewModel.clearSelection() }

    if (showDeleteDialog && state.isSelecting) {
        val count = state.selectedCount
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = {
                Text(pluralStringResource(R.plurals.delete_selected_dialog_title, count, count))
            },
            text = { Text(stringResource(R.string.delete_selected_dialog_body)) },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteDialog = false
                    viewModel.deleteSelected()
                }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            if (state.isSelecting) {
                SelectionTopBar(
                    count = state.selectedCount,
                    allShownSelected = state.allShownSelected,
                    onSelectAll = viewModel::selectAllShown,
                    onClear = viewModel::clearSelection,
                    onExport = { showExportMenu = true },
                    onDelete = { showDeleteDialog = true }
                )
            } else {
                TopAppBar(
                    title = { Text(stringResource(R.string.app_name), modifier = Modifier.semantics { heading() }) },
                    // Only two actions left here — Map and Settings moved to the
                    // bottom bar, which is what made room to breathe.
                    actions = {
                        IconButton(onClick = {
                            showSearch = !showSearch
                            if (!showSearch) viewModel.setQuery("")
                        }) {
                            Icon(
                                if (showSearch) Icons.Default.Close else Icons.Default.Search,
                                contentDescription = stringResource(R.string.action_search)
                            )
                        }

                        Box {
                            IconButton(onClick = { showSortMenu = true }) {
                                Icon(
                                    Icons.AutoMirrored.Filled.Sort,
                                    contentDescription = stringResource(R.string.action_sort)
                                )
                            }
                            DropdownMenu(
                                expanded = showSortMenu,
                                onDismissRequest = { showSortMenu = false }
                            ) {
                                SortOrder.entries.forEach { order ->
                                    DropdownMenuItem(
                                        text = { Text(stringResource(order.labelRes)) },
                                        leadingIcon = {
                                            RadioButton(
                                                selected = state.sortOrder == order,
                                                onClick = null
                                            )
                                        },
                                        onClick = {
                                            viewModel.setSortOrder(order)
                                            showSortMenu = false
                                        }
                                    )
                                }
                            }
                        }
                    },
                    scrollBehavior = scrollBehavior
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHost) }
        // No floatingActionButton of its own any more: the central Add
        // speed-dial above the bottom bar is the one Add entry (ADR-002,
        // DESIGN_SYSTEM.md §6.1). The empty state below keeps its in-content
        // call to action, which is where a first-time user is looking.
    ) { padding ->
        if (showExportMenu) {
            ExportFormatDialog(
                onDismiss = { showExportMenu = false },
                onPick = { launch ->
                    showExportMenu = false
                    launch()
                },
                onCsv = { exportCsv.launch("landpoint-selection.csv") },
                onPdf = { exportPdf.launch("landpoint-selection.pdf") },
                onGpx = { exportGpx.launch("landpoint-selection.gpx") },
                onKml = { exportKml.launch("landpoint-selection.kml") },
                onKmz = { exportKmz.launch("landpoint-selection.kmz") }
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (state.isBusy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            AnimatedVisibility(visible = showSearch) {
                SearchField(
                    query = state.query,
                    onQueryChange = viewModel::setQuery,
                    onClear = { viewModel.setQuery("") },
                    focusRequester = searchFocus
                )
            }

            if (!permission.isGranted) {
                LocationPermissionCard(
                    onRequest = permission.request,
                    modifier = Modifier.padding(16.dp),
                    blocked = permission.isBlocked
                )
            }
            when {
                state.isLoading -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }

                state.lands.isEmpty() -> EmptyState(
                    hasQuery = state.query.isNotBlank(),
                    onSaveLand = {
                        if (permission.isGranted) onNewLand() else permission.request()
                    },
                    modifier = Modifier.fillMaxSize()
                )

                else -> {
                    val noParcelLabel = stringResource(R.string.group_no_parcel)
                    // From the configuration rather than the default locale, so a
                    // month heading follows the language the app is showing.
                    val locale = LocalConfiguration.current.locales.get(0)
                    // Grouping walks the whole list, so it runs when the list or
                    // the order changes rather than on every recomposition.
                    val rows = remember(state.lands, state.sortOrder, locale, noParcelLabel) {
                        groupedRows(state.lands, state.sortOrder, locale, noParcelLabel)
                    }

                    LazyColumn(
                        // The bottom inset used to clear the list's own FAB and
                        // still clears the central Add speed-dial, which sits at
                        // the same height over the bar. Without it the last
                        // card sits under the button and cannot be scrolled out
                        // from beneath it — the whole record becomes unreachable.
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            top = 12.dp,
                            end = 16.dp,
                            bottom = 96.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (headerContent != null && state.query.isBlank()) {
                            item(key = "parcels_header") { headerContent() }
                        }

                        item(key = "summary") {
                            SummaryRow(
                                count = state.lands.size,
                                totalAreaSqm = state.totalAreaSqm,
                                areaUnit = state.areaUnit
                            )
                        }

                        itemsIndexed(
                            rows,
                            // Headings are keyed by where they sit rather than by
                            // what they say: two runs can end up reading the same,
                            // and a repeated key is what a lazy list refuses.
                            key = { index, row ->
                                when (row) {
                                    is LandRow.Header -> "header-$index"
                                    is LandRow.Item -> row.land.id
                                }
                            }
                        ) { _, row ->
                            when (row) {
                                is LandRow.Header -> GroupHeader(row)

                                is LandRow.Item -> SwipeToDeleteRow(
                                    // Selection is a grid of ticks; a swipe that
                                    // dismissed one of them mid-tick would be a
                                    // third thing the finger means at once.
                                    swipeEnabled = !state.isSelecting,
                                    onDelete = { viewModel.delete(row.land) },
                                    // Deletes, undos and re-sorts slide instead of
                                    // snapping. Relies on the stable `key` above.
                                    modifier = Modifier.animateItem()
                                ) {
                                    LandCard(
                                        land = row.land,
                                        dms = state.dms,
                                        imperial = state.imperial,
                                        areaUnit = state.areaUnit,
                                        selecting = state.isSelecting,
                                        selected = row.land.id in state.selectedIds,
                                        onToggleSelect = { viewModel.toggleSelection(row.land.id) },
                                        onClick = { onOpenLand(row.land.id) },
                                        onNavigate = { ShareUtils.navigateTo(context, row.land) },
                                        // The swipe gesture that deletes is not a
                                        // gesture TalkBack can perform, so the
                                        // action is exposed again as a custom
                                        // accessibility action — the same path,
                                        // same undo window (a11y audit, area 6).
                                        deleteActionLabel = deleteLabel.takeIf { !state.isSelecting },
                                        onDeleteAction = { viewModel.delete(row.land) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * The swipe-off-the-list row: dragging the card left deletes the land through
 * the usual undo window, dragging it right does nothing.
 *
 * The wrapper owns the gesture and the background behind the card; the card
 * itself stays untouched, so tap, long-press and navigation keep meaning exactly
 * what they mean everywhere else. Once a swipe confirms, the parcel goes through
 * [LandListViewModel.delete] — the same path as the dialog's delete — so the row
 * leaves the list the moment the pending-ids flow hides it and Undo brings it
 * straight back.
 *
 * [swipeEnabled] is off while lands are ticked: selection is a grid of ticks,
 * and a swipe that dismissed one of them mid-tick would be a third thing the
 * finger means at once.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeToDeleteRow(swipeEnabled: Boolean, onDelete: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    // Read through the state each time the swipe confirms: the lambda below is
    // captured once when the row is remembered, and a stale capture would delete
    // whichever parcel sat in this slot when it entered composition.
    val currentOnDelete by rememberUpdatedState(onDelete)
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            // Only the leftwards gesture is a delete, and it always is: the row
            // leaves the list on its own the moment the delete is scheduled, so
            // there is no "spring back and confirm later" dance to manage.
            if (value == SwipeToDismissBoxValue.EndToStart) {
                currentOnDelete()
                true
            } else {
                false
            }
        }
    )

    SwipeToDismissBox(
        state = dismissState,
        modifier = modifier,
        enableDismissFromStartToEnd = false,
        enableDismissFromEndToStart = swipeEnabled,
        gesturesEnabled = swipeEnabled,
        backgroundContent = { DeleteSwipeBackground() }
    ) {
        content()
    }
}

/** What shows behind the card as it slides away: where this swipe is heading. */
@Composable
private fun DeleteSwipeBackground() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.errorContainer),
        contentAlignment = Alignment.CenterEnd
    ) {
        Icon(
            Icons.Outlined.Delete,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(horizontal = Spacing.lg)
        )
    }
}

/**
 * How much is in view, and how much land it adds up to.
 *
 * The total follows the search rather than the database: a filtered list that
 * totalled everything would be a number for a set the user cannot see.
 */
@Composable
private fun SummaryRow(count: Int, totalAreaSqm: Double, areaUnit: SettingsRepository.AreaUnit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            pluralStringResource(R.plurals.list_summary, count, count),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (totalAreaSqm > 0.0) {
            Text(
                stringResource(
                    R.string.list_summary_total_area,
                    stringResource(
                        areaUnit.valueRes,
                        AreaFormat.value(totalAreaSqm, areaUnit)
                    )
                ),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

/**
 * A heading over a run of lands, naming what they share and counting them.
 *
 * Deliberately not pinned to the top of the screen while scrolling: `stickyHeader`
 * is still experimental, and a heading that follows the scroll is worth less than
 * one that cannot break. Marked as a heading for screen readers, which is what
 * lets them jump between runs instead of reading every card.
 */
@Composable
private fun GroupHeader(header: LandRow.Header) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 4.dp, top = 6.dp)
            .semantics { heading() },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            header.label,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f, fill = false)
        )
        Text(
            pluralStringResource(R.plurals.list_summary, header.count, header.count),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** The search box, shown under the app bar while searching. */
@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit, onClear: () -> Unit, focusRequester: FocusRequester) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        placeholder = { Text(stringResource(R.string.list_search_placeholder)) },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = onClear) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = stringResource(R.string.list_search_clear)
                    )
                }
            }
        },
        singleLine = true,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .focusRequester(focusRequester)
    )
}

/** Replaces the normal bar while lands are ticked, so the actions are the selection's. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionTopBar(
    count: Int,
    allShownSelected: Boolean,
    onSelectAll: () -> Unit,
    onClear: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit
) {
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onClear) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = stringResource(R.string.action_clear_selection)
                )
            }
        },
        title = { Text(pluralStringResource(R.plurals.selection_count, count, count)) },
        actions = {
            if (!allShownSelected) {
                IconButton(onClick = onSelectAll) {
                    Icon(
                        Icons.Default.SelectAll,
                        contentDescription = stringResource(R.string.action_select_all)
                    )
                }
            }
            IconButton(onClick = onExport) {
                Icon(
                    Icons.Outlined.FileDownload,
                    contentDescription = stringResource(R.string.action_export_selected)
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Outlined.Delete,
                    contentDescription = stringResource(R.string.action_delete_selected),
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    )
}

/**
 * Which file the selection becomes. The same five formats the settings screen
 * offers for the whole database, so nothing new has to be learned here.
 */
@Composable
private fun ExportFormatDialog(
    onDismiss: () -> Unit,
    onPick: (() -> Unit) -> Unit,
    onCsv: () -> Unit,
    onPdf: () -> Unit,
    onGpx: () -> Unit,
    onKml: () -> Unit,
    onKmz: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.export_selected_dialog_title)) },
        text = {
            Column {
                listOf(
                    R.string.settings_export_csv to onCsv,
                    R.string.settings_export_pdf to onPdf,
                    R.string.settings_export_gpx to onGpx,
                    R.string.settings_export_kml to onKml,
                    R.string.settings_export_kmz to onKmz
                ).forEach { (labelRes, action) ->
                    TextButton(
                        onClick = { onPick(action) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(labelRes), modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

@Composable
private fun EmptyState(hasQuery: Boolean, onSaveLand: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
            modifier = Modifier.padding(horizontal = Spacing.xxl, vertical = Spacing.xxl)
        ) {
            // A faint parcel outline stands in for the map the user is about to
            // draw on: the same icon the FAB carries, at a calmer alpha so the
            // headline reads first.
            Icon(
                Icons.Outlined.Map,
                contentDescription = null,
                modifier = Modifier.size(72.dp),
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
            )
            Spacer(Modifier.height(Spacing.sm))
            Text(
                stringResource(
                    if (hasQuery) R.string.list_no_matches_title else R.string.list_empty_title
                ),
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center
            )
            Text(
                stringResource(
                    if (hasQuery) R.string.list_no_matches_body else R.string.list_empty_body
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            // The empty list is the one place an inline primary action earns its
            // keep: the central Add speed-dial is there, but a centered CTA
            // reads as the next step rather than a floating afterthought. A
            // filtered "no matches" state has nothing to save, so the CTA
            // stays out of the way there.
            if (!hasQuery) {
                Spacer(Modifier.height(Spacing.sm))
                Button(onClick = onSaveLand) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Spacer(Modifier.width(Spacing.sm))
                    Text(stringResource(R.string.list_empty_cta))
                }
            }
        }
    }
}
