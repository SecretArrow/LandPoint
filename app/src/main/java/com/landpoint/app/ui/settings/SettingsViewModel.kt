package com.landpoint.app.ui.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.landpoint.app.PendingDeletes
import com.landpoint.app.R
import com.landpoint.app.data.BasemapMode
import com.landpoint.app.data.LandRepository
import com.landpoint.app.data.SettingsRepository
import com.landpoint.app.data.db.DatabaseCipher
import com.landpoint.app.data.db.DatabaseStorage
import com.landpoint.app.data.export.BackupManager
import com.landpoint.app.data.export.DuplicateStrategy
import com.landpoint.app.data.export.ImportExportManager
import com.landpoint.app.data.export.PdfExporter
import com.landpoint.app.map.offline.ArchiveStore
import com.landpoint.app.map.offline.CopyFailed
import com.landpoint.app.map.offline.Damaged
import com.landpoint.app.map.offline.MapKind
import com.landpoint.app.map.offline.OfflineArchive
import com.landpoint.app.map.offline.OfflineDownloadCoordinator
import com.landpoint.app.map.offline.PmtilesResult
import com.landpoint.app.map.offline.TilePrefetchPlan
import com.landpoint.app.map.offline.UnsupportedType
import com.landpoint.app.ui.application
import com.landpoint.app.ui.container
import com.landpoint.app.util.AppStrings
import com.landpoint.app.util.Localization
import com.landpoint.app.util.formatBytes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SettingsUiState(
    val language: SettingsRepository.Language = SettingsRepository.Language.SYSTEM,
    val darkMode: SettingsRepository.DarkMode = SettingsRepository.DarkMode.SYSTEM,
    val dynamicColor: Boolean = false,
    val coordFormat: SettingsRepository.CoordFormat = SettingsRepository.CoordFormat.DECIMAL,
    val units: SettingsRepository.Units = SettingsRepository.Units.METRIC,
    val areaUnit: SettingsRepository.AreaUnit = SettingsRepository.AreaUnit.SQM,
    /**
     * Which map the screens draw, resolved against what is on the device — the
     * same answer [com.landpoint.app.ui.components.MapPrefsViewModel] gives the
     * map screens, read here so Settings can offer the same choice as a section
     * rather than only a sheet. Resolved (never null) so the section's radio
     * buttons have a truth to show even before the stored preference emits.
     */
    val basemap: BasemapMode = BasemapMode.STREET,
    /**
     * Whether an imported vector map exists, which decides if [BasemapMode.IMPORTED]
     * can be picked at all. Derived from the offline archives already listed in this
     * state rather than a second read of the same directory.
     */
    val hasVectorMap: Boolean = false,
    val privacy: SettingsRepository.Privacy = SettingsRepository.Privacy(),
    val duplicateStrategy: DuplicateStrategy = DuplicateStrategy.SKIP,
    /** Set while a password-protected archive is waiting to be unlocked. */
    val restorePrompt: RestorePrompt? = null,
    val landCount: Int = 0,
    val offlineArchives: List<OfflineArchive> = emptyList(),
    /** Bytes taken by imported archives, which the user can free by removing one. */
    val archiveBytes: Long = 0,
    /** How many areas have been downloaded, for the row that opens their screen. */
    val downloadedAreas: Int = 0,
    /** How many parcels are sitting in the recently-deleted bin. */
    val binCount: Int = 0,
    /**
     * Whether the periodic tile-prefetch job is allowed to run. Off by default;
     * surfaced so the Settings switch shows the same value the worker reads.
     */
    val autoPrefetchTiles: Boolean = false,
    /**
     * The battery percentage the prefetch gate enforces, formatted into the
     * switch's hint so the user reads the same number the gate does.
     */
    val prefetchBatteryThreshold: Int = TilePrefetchPlan.DEFAULT_BATTERY_THRESHOLD_PERCENT,
    val isBusy: Boolean = false,
    val message: String? = null
)

/**
 * A restore that stopped because the file is locked. [wrong] tells the dialog to
 * say the last attempt failed, rather than asking as if for the first time.
 */
data class RestorePrompt(val uri: Uri, val wrong: Boolean = false)

/** The four in-memory flows, grouped to stay inside combine()'s five-flow limit. */
private data class TaskState(val busy: Boolean, val message: String?, val strategy: DuplicateStrategy, val restorePrompt: RestorePrompt?)

/** Offline map state, read off the filesystem rather than from a Flow. */
private data class OfflineState(
    val archives: List<OfflineArchive> = emptyList(),
    val archiveBytes: Long = 0,
    val downloadedAreas: Int = 0
) {
    /**
     * Whether one of the archives is a vector map. Raster archives are imagery,
     * which [MapKind.RASTER_ARCHIVE] covers: they do not make IMPORTED a
     * basemap, they are what a raster archive is drawn through already.
     */
    val hasVectorMap: Boolean get() = archives.any { it.kind == MapKind.VECTOR }
}

/**
 * The two prefetch flows paired, to stay inside combine()'s five-flow limit the
 * rest of this ViewModel already leans on.
 */
private data class PrefetchState(val enabled: Boolean = false, val threshold: Int = TilePrefetchPlan.DEFAULT_BATTERY_THRESHOLD_PERCENT)

/**
 * The stored basemap, grouped with the coordinate format and privacy pair — the
 * three-flow group it joined rather than a sixth branch of the outer combine.
 */
private data class BasemapAnd(
    val basemap: BasemapMode?,
    val format: SettingsRepository.CoordFormat,
    val privacy: SettingsRepository.Privacy
)

class SettingsViewModel(
    private val settings: SettingsRepository,
    private val repository: LandRepository,
    /**
     * Whether the records on this phone are actually encrypted.
     *
     * Its own flow rather than a field of [SettingsUiState]: `uiState` is already at
     * combine()'s five-flow limit, and this belongs to the storage layer rather than
     * to anything the user set here.
     */
    val storage: StateFlow<DatabaseStorage>,
    private val importExport: ImportExportManager,
    private val backupManager: BackupManager,
    private val pdfExporter: PdfExporter,
    private val archiveStore: ArchiveStore,
    private val downloads: OfflineDownloadCoordinator,
    private val strings: AppStrings,
    private val pendingDeletes: PendingDeletes,
    /**
     * Application context, for enqueuing the one-shot prefetch work behind the
     * "Refresh offline tiles now" action. Held as the application context so the
     * ViewModel does not outlive whatever screen launched it.
     */
    private val appContext: android.content.Context
) : ViewModel() {

    private val busy = MutableStateFlow(false)
    private val message = MutableStateFlow<String?>(null)
    private val duplicateStrategy = MutableStateFlow(DuplicateStrategy.SKIP)
    private val restorePrompt = MutableStateFlow<RestorePrompt?>(null)
    private val offline = MutableStateFlow(OfflineState())

    val uiState: StateFlow<SettingsUiState> = combine(
        combine(
            settings.language,
            settings.darkMode,
            settings.dynamicColor
        ) { lang, dark, dynamic -> Triple(lang, dark, dynamic) },
        // Grouped with the coordinate format to stay inside combine()'s
        // five-flow limit: like it, this is a stored preference that resolves
        // against device state (here, whether the chosen IMPORTED can draw).
        combine(settings.basemap, settings.coordFormat, settings.privacy) { basemap, format, privacy ->
            BasemapAnd(basemap, format, privacy)
        },
        combine(
            settings.units,
            settings.areaUnit,
            combine(settings.autoPrefetchTiles, settings.prefetchBatteryThreshold) { on, threshold ->
                PrefetchState(enabled = on, threshold = threshold)
            }
        ) { units, area, prefetch -> Triple(units, area, prefetch) },
        // Paired to stay inside combine()'s five-flow limit.
        combine(repository.observeCount(), repository.observeRecentlyDeletedCount(), offline) { count, binCount, maps ->
            Triple(count, binCount, maps)
        },
        combine(busy, message, duplicateStrategy, restorePrompt) { b, m, d, prompt ->
            TaskState(b, m, d, prompt)
        }
    ) { appearance, basemapAndFormat, unitsAndArea, countAndMaps, task ->
        val (language, dark, dynamic) = appearance
        val (storedBasemap, format, privacy) = basemapAndFormat
        val (units, areaUnit, prefetch) = unitsAndArea
        val (count, binCount, maps) = countAndMaps
        SettingsUiState(
            language = language,
            darkMode = dark,
            dynamicColor = dynamic,
            coordFormat = format,
            units = units,
            areaUnit = areaUnit,
            privacy = privacy,
            basemap = BasemapMode.resolve(storedBasemap, maps.hasVectorMap),
            hasVectorMap = maps.hasVectorMap,
            duplicateStrategy = task.strategy,
            restorePrompt = task.restorePrompt,
            landCount = count,
            binCount = binCount,
            offlineArchives = maps.archives,
            archiveBytes = maps.archiveBytes,
            downloadedAreas = maps.downloadedAreas,
            autoPrefetchTiles = prefetch.enabled,
            prefetchBatteryThreshold = prefetch.threshold,
            isBusy = task.busy,
            message = task.message
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState()
    )

    init {
        refreshOfflineMaps()
    }

    fun setLanguage(language: SettingsRepository.Language) {
        // Applied eagerly so any message produced by this same tap is already in
        // the new language; the DataStore write then makes it stick.
        Localization.setActive(language)
        viewModelScope.launch { settings.setLanguage(language) }
    }

    fun setDarkMode(mode: SettingsRepository.DarkMode) {
        viewModelScope.launch { settings.setDarkMode(mode) }
    }

    fun setDynamicColor(enabled: Boolean) {
        viewModelScope.launch { settings.setDynamicColor(enabled) }
    }

    fun setCoordFormat(format: SettingsRepository.CoordFormat) {
        viewModelScope.launch { settings.setCoordFormat(format) }
    }

    fun setUnits(units: SettingsRepository.Units) {
        viewModelScope.launch { settings.setUnits(units) }
    }

    /**
     * The basemap the map screens will draw after this. The same write the
     * map-screen sheet makes through
     * [com.landpoint.app.ui.components.MapPrefsViewModel.select], so a choice
     * made here and a choice made there can never drift apart.
     *
     * The resolved mode can differ from the stored one for the one case that
     * resolves itself: picking IMPORTED without an imported map is the sheet's
     * unselectable row, not something this setter has to guard.
     */
    fun setBasemap(mode: BasemapMode) {
        viewModelScope.launch { settings.setBasemap(mode) }
    }

    fun setAreaUnit(unit: SettingsRepository.AreaUnit) {
        viewModelScope.launch { settings.setAreaUnit(unit) }
    }

    fun setAppLock(enabled: Boolean) {
        viewModelScope.launch { settings.setAppLock(enabled) }
    }

    fun setSecureScreen(enabled: Boolean) {
        viewModelScope.launch { settings.setSecureScreen(enabled) }
    }

    /**
     * Stores the crash-reporting switch (ADR-011). Whether reporting can actually
     * arm is decided downstream — the row is disabled on builds without an
     * endpoint, and the gate in [com.landpoint.app.crash.CrashReporting] checks
     * both answers before touching ACRA.
     */
    fun setCrashReports(enabled: Boolean) {
        viewModelScope.launch { settings.setCrashReports(enabled) }
    }

    /**
     * Puts the first-run introduction back.
     *
     * It says where the records are kept and that nothing is copied off the phone
     * — worth being able to re-read, and worth being able to show to whoever is
     * handed the phone next.
     */
    fun replayOnboarding() {
        viewModelScope.launch { settings.setOnboardingDone(false) }
    }

    fun setStripPhotoLocation(enabled: Boolean) {
        viewModelScope.launch { settings.setStripPhotoLocation(enabled) }
    }

    /**
     * Stores the auto-prefetch switch. Whether the periodic job is actually
     * scheduled is decided in [com.landpoint.app.LandPointApp], which watches
     * this same flow and brings the schedule up or down — the switch and the
     * schedule can never disagree for longer than it takes the flow to emit.
     */
    fun setAutoPrefetchTiles(enabled: Boolean) {
        viewModelScope.launch { settings.setAutoPrefetchTiles(enabled) }
    }

    /**
     * The "Refresh offline tiles now" action: enqueues a one-shot prefetch that
     * runs through the same WiFi-and-battery gate as the periodic job.
     *
     * The gate is re-checked inside the worker, so this is safe to offer even
     * when auto-prefetch is off — someone who wants the tiles once without the
     * background job is exactly the use case. Nothing is awaited here: the
     * worker runs on WorkManager's own scheduler, and a snackbar says the run
     * was queued rather than pretending it has already finished.
     */
    fun refreshTilesNow() {
        com.landpoint.app.map.offline.TilePrefetchWorker.runNow(appContext)
        message.value = strings.get(R.string.settings_prefetch_refresh_done)
    }

    fun setDuplicateStrategy(strategy: DuplicateStrategy) {
        duplicateStrategy.value = strategy
    }

    fun exportJson(uri: Uri) = runTask {
        val lands = repository.getAllLands()
        val result = importExport.exportJson(uri, lands)
        if (result.isFailure) {
            strings.get(R.string.msg_backup_failed, result.error ?: "")
        } else {
            strings.plural(R.plurals.msg_backed_up, result.count)
        }
    }

    /**
     * Full backup: land records plus their photos, in one file the user keeps
     * themselves. Nothing leaves the device — the archive is written to whatever
     * location the system file picker returned.
     */
    fun backupArchive(uri: Uri, passphrase: String? = null) = runTask {
        // Wiped straight after use. The String behind it cannot be — Compose text
        // fields deal in Strings — so this shortens the window rather than
        // closing it, which is still worth doing.
        val secret = passphrase?.takeIf { it.isNotEmpty() }?.toCharArray()
        val result = try {
            backupManager.backup(uri, secret)
        } finally {
            secret?.fill('\u0000')
        }
        when {
            result.isFailure -> strings.get(R.string.msg_backup_failed, result.error ?: "")
            // Say so when photo files had gone missing; a silently smaller
            // archive would look complete until the day it was needed.
            result.missingPhotos > 0 -> strings.get(
                R.string.msg_backup_archive_partial,
                result.lands,
                result.photos,
                result.missingPhotos
            )
            else -> strings.get(R.string.msg_backup_archive_done, result.lands, result.photos)
        }
    }

    fun restoreArchive(uri: Uri, passphrase: String? = null) = runTask {
        val secret = passphrase?.takeIf { it.isNotEmpty() }?.toCharArray()
        val result = try {
            backupManager.restore(uri, duplicateStrategy.value, secret)
        } finally {
            secret?.fill('\u0000')
        }
        val applied = result.result
        if (result.needsPassphrase) {
            // Not an error the user has to read and dismiss: it is a question, so
            // ask it. The dialog carries whether the last answer was wrong.
            restorePrompt.value = RestorePrompt(uri, wrong = result.wrongPassphrase)
            null
        } else if (result.isFailure || applied == null) {
            restorePrompt.value = null
            strings.get(R.string.msg_restore_failed, result.error ?: "")
        } else {
            restorePrompt.value = null
            summarise(applied.imported, applied.skipped, applied.replaced, applied.invalid) +
                if (applied.photos > 0) {
                    strings.plural(R.plurals.msg_restore_photos, applied.photos)
                } else {
                    ""
                }
        }
    }

    fun exportCsv(uri: Uri) = runTask {
        val lands = repository.getAllLands()
        val result = importExport.exportCsv(uri, lands)
        if (result.isFailure) {
            strings.get(R.string.msg_csv_failed, result.error ?: "")
        } else {
            strings.plural(R.plurals.msg_exported, result.count)
        }
    }

    fun exportGpx(uri: Uri) = runTask {
        val lands = repository.getAllLands()
        val result = importExport.exportGpx(uri, lands)
        if (result.isFailure) {
            strings.get(R.string.msg_geo_export_failed, result.error ?: "")
        } else {
            strings.plural(R.plurals.msg_exported, result.count)
        }
    }

    fun exportKml(uri: Uri) = runTask {
        val lands = repository.getAllLands()
        val result = importExport.exportKml(uri, lands)
        if (result.isFailure) {
            strings.get(R.string.msg_geo_export_failed, result.error ?: "")
        } else {
            strings.plural(R.plurals.msg_exported, result.count)
        }
    }

    fun exportKmz(uri: Uri) = runTask {
        val lands = repository.getAllLands()
        val result = importExport.exportKmz(uri, lands)
        if (result.isFailure) {
            strings.get(R.string.msg_geo_export_failed, result.error ?: "")
        } else {
            strings.plural(R.plurals.msg_exported, result.count)
        }
    }

    fun exportPdfReport(uri: Uri) = runTask {
        val lands = repository.getAllLands()
        val dms = uiState.value.coordFormat == SettingsRepository.CoordFormat.DMS
        val result = pdfExporter.exportReport(uri, lands, dms, uiState.value.areaUnit)
        if (result.isFailure) {
            strings.get(R.string.msg_pdf_failed, result.error ?: "")
        } else {
            strings.plural(R.plurals.msg_report_saved, result.count)
        }
    }

    fun importJson(uri: Uri) = importFrom(uri)

    fun importCsv(uri: Uri) = importFrom(uri)

    /**
     * Re-reads what is stored offline; cheap enough to call on every visit.
     *
     * Two separate stores, and the distinction matters to the user: archives are
     * files they brought themselves and can delete here, while downloaded areas live
     * in MapLibre's own database and are managed on their own screen.
     */
    fun refreshOfflineMaps() {
        viewModelScope.launch {
            downloads.refresh()
            offline.value = OfflineState(
                archives = archiveStore.archives(),
                archiveBytes = archiveStore.archiveBytes(),
                downloadedAreas = downloads.saved.value.size
            )
        }
    }

    /** The file types [importOfflineMap] can read, for the picker's hint. */
    fun supportedArchiveTypes(): Set<String> = archiveStore.supportedExtensions()

    fun importOfflineMap(uri: Uri) = runTask {
        val result = archiveStore.importArchive(uri)
        refreshOfflineMaps()
        when (val error = result.error) {
            null -> strings.get(R.string.msg_offline_map_added, result.name ?: "")
            is UnsupportedType -> strings.get(
                R.string.msg_offline_map_unsupported,
                error.extension
            )
            is CopyFailed -> strings.get(
                R.string.msg_offline_map_failed,
                error.reason ?: ""
            )
            // A file that is the right type but not usable. Said as its own case
            // because the fix differs per reason and only the reason knows which.
            is Damaged -> strings.get(
                R.string.msg_offline_map_damaged,
                describe(error.reason)
            )
        }
    }

    /**
     * Re-checks a stored archive against the checksum written when it was imported.
     *
     * Worth offering rather than only checking at import: these files are large, they
     * sit on the phone for months, and a map that has quietly rotted draws nothing
     * with no more explanation than an empty screen.
     */
    fun verifyOfflineMap(name: String) = runTask {
        when (archiveStore.verify(name)) {
            true -> strings.get(R.string.msg_offline_map_intact, name)
            false -> strings.get(R.string.msg_offline_map_corrupt, name)
            // Imported before checksums were recorded, so there is nothing to
            // compare against. Not a failure, and not something to imply is one.
            null -> strings.get(R.string.msg_offline_map_unverifiable, name)
        }
    }

    fun deleteOfflineMap(name: String) = runTask {
        val deleted = archiveStore.deleteArchive(name)
        refreshOfflineMaps()
        if (deleted) {
            strings.get(R.string.msg_offline_map_removed, name)
        } else {
            strings.get(R.string.msg_offline_map_failed, name)
        }
    }

    /** Why an archive was refused, in one clause that finishes the sentence. */
    private fun describe(reason: PmtilesResult): String = when (reason) {
        is PmtilesResult.Truncated -> strings.get(
            R.string.pmtiles_truncated,
            formatBytes(reason.actualBytes),
            formatBytes(reason.expectedBytes)
        )
        is PmtilesResult.WrongVersion -> strings.get(R.string.pmtiles_wrong_version, reason.version)
        PmtilesResult.NotPmtiles -> strings.get(R.string.pmtiles_not_pmtiles)
        PmtilesResult.Unreadable -> strings.get(R.string.pmtiles_unreadable)
        PmtilesResult.Empty -> strings.get(R.string.pmtiles_empty)
        PmtilesResult.UnknownTileType -> strings.get(R.string.pmtiles_unknown_tiles)
        // Never reached: an Ok header is not an error. Mapped anyway because a
        // sealed `when` with no branch for it would not compile.
        is PmtilesResult.Ok -> strings.get(R.string.pmtiles_not_pmtiles)
    }

    /** Both entry points funnel here — the manager sniffs the content itself. */
    private fun importFrom(uri: Uri) = runTask {
        val result = importExport.import(uri, duplicateStrategy.value)
        if (result.isFailure) {
            strings.get(R.string.msg_import_failed, result.error ?: "")
        } else {
            summarise(result.imported, result.skipped, result.replaced, result.invalid)
        }
    }

    private fun summarise(imported: Int, skipped: Int, replaced: Int, invalid: Int): String = buildString {
        append(strings.get(R.string.msg_import_imported, imported))
        if (replaced > 0) append(strings.get(R.string.msg_import_replaced, replaced))
        if (skipped > 0) append(strings.plural(R.plurals.msg_import_skipped, skipped))
        if (invalid > 0) append(strings.plural(R.plurals.msg_import_invalid, invalid))
    }

    /** [block] returns the line to show, or null when there is nothing to say. */
    private fun runTask(block: suspend () -> String?) {
        viewModelScope.launch {
            busy.value = true
            message.value = runCatching {
                // A backup or export reads the database directly, so a delete
                // still inside its undo window would otherwise be written back
                // out into the file as if it had never happened.
                pendingDeletes.flush()
                block()
            }.getOrElse {
                strings.get(
                    R.string.msg_generic_error,
                    it.message ?: it::class.simpleName.orEmpty()
                )
            }
            busy.value = false
        }
    }

    fun dismissRestorePrompt() {
        restorePrompt.value = null
    }

    fun consumeMessage() {
        message.value = null
    }

    /** Lets the screen surface a problem it detected itself, e.g. no browser. */
    fun showMessage(text: String) {
        message.value = text
    }

    companion object {
        val Factory = viewModelFactory {
            initializer {
                val c = container()
                SettingsViewModel(
                    c.settings,
                    // Read after the repository on purpose: resolving that is what
                    // builds the database, and until it is built there is nothing
                    // to report about how it is stored.
                    c.repository,
                    DatabaseCipher.storage,
                    c.importExport,
                    c.backupManager,
                    c.pdfExporter,
                    c.archiveStore,
                    c.offlineDownloads,
                    c.strings,
                    c.pendingDeletes,
                    appContext = application()
                )
            }
        }
    }
}
