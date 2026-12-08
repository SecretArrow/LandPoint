package com.landpoint.app.crash

import android.app.Application
import android.content.Context
import android.util.Log
import com.landpoint.app.BuildConfig
import com.landpoint.app.R
import com.landpoint.app.data.SettingsRepository
import com.landpoint.app.util.AppStrings
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.acra.ACRA
import org.acra.ReportField
import org.acra.config.CoreConfigurationBuilder
import org.acra.config.HttpSenderConfigurationBuilder
import org.acra.config.ToastConfigurationBuilder
import org.acra.data.StringFormat

/**
 * Opt-in crash reporting, and the reason it can be opted into at all.
 *
 * The contract (ADR-011) is that crash reporting is dead unless the user turns
 * it on in Settings — and "dead" is meant literally: while the switch is off,
 * ACRA is never initialised in this process, so no collector is registered, no
 * report is ever written to disk, and nothing is sent. There is no shared state
 * between an opt-in that has not happened yet and one the user took back.
 *
 * The settings flow drives the whole lifecycle. [start] collects it once, and
 * every change to the switch re-runs [apply]:
 *
 * - off at launch → [ACRA.init] is simply never reached;
 * - switched on mid-session → ACRA is brought up then and there;
 * - switched off mid-session → the reporter is disabled in place. ACRA 5.x has
 *   no `deinit`, so the initialized machinery lingers until the process dies,
 *   but with its uncaught-exception handler removed it neither collects nor
 *   sends again; a later launch finds the switch off and never initialises.
 *
 * What a report contains is fixed here, not left to ACRA's defaults. The
 * default report carries thirty fields — logcat output, file paths, memory
 * sizes, the full `BuildConfig`, device identifiers, display and configuration
 * dumps — none of which a land-parcel app needs in order to learn that it
 * crashed. ACRA's collectors only run for the fields the configuration asks
 * for (`BaseReportFieldCollector.shouldCollect` is a `reportContent.contains`),
 * so naming the four fields below is not merely a filter at send time: the
 * logcat is never read, the filesystem never walked, and nothing else leaves
 * the phone. The kept set is the smallest that says "the app crashed, here,
 * for this reason":
 *
 * - [ReportField.STACK_TRACE] — where it broke, which is the whole point;
 * - [ReportField.ANDROID_VERSION] — because a stack trace means nothing
 *   without the platform it happened on;
 * - [ReportField.APP_VERSION_NAME] and [ReportField.APP_VERSION_CODE] — which
 *   build is broken. The pair, not just the human-readable name, so a report
 *   from an early sideload can be told apart from a patched one.
 *
 * The database is never attached (no attachment URIs are configured, and
 * attachments are opt-in by their absence), user records and preferences are
 * outside the report by construction, and the version fields carry nothing
 * that identifies the device or its owner.
 *
 * Two further switches round the edges off: `alsoReportToAndroidFramework`
 * stays false so ACRA does not feed the same crash to the OS handler on top of
 * its own handling, and reports are not sent from debug builds — those never
 * reach users, so a stack trace from one has no reader worth the bytes.
 *
 * Sending goes to [BuildConfig.ACRA_ENDPOINT], an address baked per build and
 * deliberately empty in the repo's default. A blank endpoint keeps the whole
 * feature off — [endpointConfigured] is the gate, and the Settings row reads it
 * too, so a build without a destination says so on the screen instead of
 * letting a switch do nothing.
 *
 * The crash itself is announced with a toast ([R.string.crash_report_toast]),
 * not ACRA's dialog: whoever is mid-measurement on a hillside gets a line at
 * the bottom of the screen, not a question to answer before their work dies.
 * The toast's language is the one in force when ACRA is armed, which for a
 * switch flipped mid-session is the current in-app language, and on the first
 * launch after an install the system's.
 *
 * ACRA's own preference file stays untouched; the switch of record is the app's
 * DataStore, and the two can never disagree because only this class ever calls
 * [ACRA.init].
 *
 * Since Phase 10 (ADR-012) the graph constructs it — [Singleton], one per
 * process, reached only from the Application. The constructor keeps the plain
 * shape it always had, so nothing about arming ACRA changes with how the
 * instance is handed out.
 */
@Singleton
class CrashReporting @Inject constructor(
    // The @ApplicationContext qualifier binds Context, not Application; the
    // concrete instance it hands out is the HiltAndroidApp subclass, so the
    // cast at [ACRA.init] below is always a no-op at runtime.
    @ApplicationContext private val application: Context,
    private val settings: SettingsRepository,
    private val strings: AppStrings
) {

    /**
     * Lives as long as the process does — like the Application it watches and
     * like ACRA itself once armed. Its only work is a single DataStore read at
     * startup and an occasional re-read when the switch moves.
     */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun start() {
        scope.launch {
            settings.privacy
                .map { it.crashReports }
                .distinctUntilChanged()
                .collect { apply(it) }
        }
    }

    /**
     * Brings ACRA to the state the switch asks for. Guarded so a burst of
     * settings writes cannot race two initialisations against each other; ACRA
     * tolerates a second init but only warns, and the warning would be ours to
     * answer for.
     */
    private fun apply(settingOn: Boolean) = synchronized(this) {
        val armed = settingOn && endpointConfigured(BuildConfig.ACRA_ENDPOINT)
        when {
            armed && !ACRA.isInitialised -> initAcra()
            armed -> ACRA.errorReporter.setEnabled(true)
            ACRA.isInitialised -> ACRA.errorReporter.setEnabled(false)
        }
    }

    private fun initAcra() {
        val builder = CoreConfigurationBuilder()
            .withBuildConfigClass(BuildConfig::class.java)
            .withReportFormat(StringFormat.JSON)
            .withReportContent(
                ReportField.STACK_TRACE,
                ReportField.ANDROID_VERSION,
                ReportField.APP_VERSION_NAME,
                ReportField.APP_VERSION_CODE
            )
            .withAlsoReportToAndroidFramework(false)
            .withSendReportsInDevMode(false)
            .withPluginConfigurations(
                // The whole interaction: one line, no buttons. Reports go out
                // on their own; the user is never asked anything.
                ToastConfigurationBuilder()
                    .withText(strings.get(R.string.crash_report_toast))
                    .build(),
                HttpSenderConfigurationBuilder()
                    .withUri(BuildConfig.ACRA_ENDPOINT)
                    .build()
            )
        try {
            ACRA.init(application as Application, builder)
        } catch (e: IllegalStateException) {
            // A double init would take this path rather than the armed check
            // above only if it raced itself; losing the race is fine, keeping
            // the app alive matters.
            Log.w(TAG, "ACRA was already armed", e)
        }
    }

    companion object {

        private const val TAG = "CrashReporting"

        /**
         * Whether this build has anywhere to send a crash report. A pure gate,
         * on purpose: the Settings row consults it to disable the switch and
         * say why, and the tests pin it without any Android in the loop.
         */
        fun endpointConfigured(endpoint: String): Boolean = endpoint.isNotBlank()
    }
}
