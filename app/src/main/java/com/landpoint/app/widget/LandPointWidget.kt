package com.landpoint.app.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.DayNightColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.landpoint.app.MainActivity
import com.landpoint.app.R
import com.landpoint.app.data.db.LandDatabase
import com.landpoint.app.ui.theme.Green10
import com.landpoint.app.ui.theme.Green40
import com.landpoint.app.ui.theme.Green80
import com.landpoint.app.ui.theme.Green90
import com.landpoint.app.ui.theme.Neutral6
import kotlinx.coroutines.flow.first

/**
 * How the widget reads the parcel count. The production loader goes through the
 * same process-wide database the rest of the app reads — `LandDatabase.get`'s
 * companion keeps the singleton, so the widget pays nothing extra for
 * isolation — and the seam exists so a JVM test can hand the widget a fixed
 * count without a database, an emulator or a launcher process in the loop.
 */
typealias ParcelCountLoader = suspend (Context) -> Int

/**
 * The count the widget shows: parcels whose record is live. The recently-
 * deleted bin's residents (Phase 3) do not count, exactly as the records list
 * does not show them.
 */
val defaultParcelCount: ParcelCountLoader =
    { context -> LandDatabase.get(context).landDao().observeCount().first() }

/**
 * The Phase 10 home-screen widget (docs/IMPLEMENTATION_PLAN.md, item 3): the
 * count of saved parcels and a tap-to-add shortcut. Read-only by design — the
 * widget renders one number and hands one intent to the app; nothing on the
 * home screen can write to the data, and no data leaves the app.
 *
 * Tap-to-add: the whole surface is the shortcut. Tapping the widget starts
 * [MainActivity] with [MainActivity.EXTRA_OPEN_ADD_ON_START] set, and the
 * records screen opens the add flow once the lock gate and (if needed) the
 * introduction are through — a widget tap must never be a way around the
 * app lock, so the extra is honoured only inside the gate, never before it.
 *
 * Count freshness is two mechanisms, deliberately unglamorous: the system's
 * own `updatePeriodMillis` schedule (30 minutes, declared in
 * landpoint_widget_info.xml) and a one-shot refresh from
 * [com.landpoint.app.LandPointApp.onCreate] — so a widget is at most one app
 * launch behind what the records screen shows. A real-time feed from inside
 * the app would couple the data layer to the launcher process for no gain: a
 * parcel count is not a clock.
 *
 * The count loader rides a constructor seam ([defaultParcelCount] in
 * production) rather than injection: a Glance receiver is a plain
 * BroadcastReceiver, and threading the graph into the launcher's update path
 * would buy nothing the process-wide database has not already paid for.
 */
class LandPointWidget(private val countLoader: ParcelCountLoader = defaultParcelCount) : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val count = countLoader(context)
        val countText = context.resources.getQuantityString(R.plurals.widget_count, count, count)
        val hintText = context.getString(R.string.widget_add_hint)
        val tapToAdd = actionStartActivity(tapToAddIntent(context))
        provideContent { Content(countText, hintText, tapToAdd) }
    }

    /**
     * Palette note: a widget composes outside the app's Compose theme, so the
     * Material roles the screens read do not exist here. The day/night pairs
     * below are the same values the theme spells out in ui/theme/Color.kt —
     * paper surface, green ink — restated through [DayNightColorProvider] so
     * the launcher picks the half it needs without a values-night resource
     * this surface alone would carry.
     */
    @Suppress("RestrictedApi") // androidx.glance.color.DayNightColorProvider is
    // restricted to the Glance library itself, but it is the only public bridge
    // for a day/night color pair without a values-night resource; the call is
    // stable and used exactly as documented. ADR-010 note: this suppression is
    // scoped to this composable, not file-wide.
    @Composable
    private fun Content(countText: String, hintText: String, tapToAdd: Action) {
        Box(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(DayNightColorProvider(Paper, Neutral6))
                .padding(12.dp)
                .clickable(tapToAdd)
        ) {
            Column(
                modifier = GlanceModifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    countText,
                    style = TextStyle(
                        color = DayNightColorProvider(Green10, Green90),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                )
                Text(
                    hintText,
                    style = TextStyle(
                        color = DayNightColorProvider(Green40, Green80),
                        fontSize = 12.sp
                    )
                )
            }
        }
    }

    companion object {
        /**
         * The tap-to-add intent: the widget hands the app one intent with the
         * add-flow extra set. Built here rather than inline in the composition
         * so the contract between the widget and the app — one action, one
         * extra — stays a unit-testable function.
         */
        fun tapToAddIntent(context: Context): Intent = Intent(context, MainActivity::class.java)
            .setAction(MainActivity.ACTION_WIDGET_ADD_PARCEL)
            .putExtra(MainActivity.EXTRA_OPEN_ADD_ON_START, true)
    }
}

/** The paper surface the screens draw on, restated for the launcher's day half. */
private val Paper = Color(0xFFFAFDF8)
