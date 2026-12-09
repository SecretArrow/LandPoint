package com.landpoint.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.os.Process
import android.os.UserHandle
import androidx.test.core.app.ApplicationProvider
import com.landpoint.app.MainActivity
import com.landpoint.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The Phase 10 widget, checked on the JVM. Three questions are answerable
 * here, and one deliberately is not:
 *
 * Answerable — what the system is told: the manifest registers the receiver
 * as a widget provider pointing at landpoint_widget_info, with a bound id and
 * an AppWidgetManager shadow in the loop (the plan's CI note). Answerable —
 * the tap-to-add contract: the intent the widget builds carries the action
 * and the extra MainActivity honours. Answerable — the words the widget
 * shows: the pluralised count and the hint resolve correctly from resources,
 * in both locales.
 *
 * Not answerable on the JVM: the composed RemoteViews tree. Glance 1.1 on an
 * API 31+ sandbox renders through RemoteCompose, whose RemoteViews are
 * interpreted at inflation time in the launcher's process — Robolectric can
 * inflate them, but not into a readable text tree, and the composition
 * session does not publish a view the shadow can assert on. The count that
 * feeds that composition is checked through its loader seam instead
 * (WidgetCountLoaderTest), and the composed widget is verified on the
 * emulator like every other screen, by the eyes and by the e2e suite.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class WidgetTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    /**
     * The provider the shadow must know about: registered on both maps the
     * shadow keeps — the plain installed list and the per-profile one —
     * because Glance resolves glance ids through the per-profile query while
     * older paths read the plain one.
     */
    @Test
    fun `widget binds through the AppWidgetManager shadow`() {
        val manager = AppWidgetManager.getInstance(context)
        val provider = ComponentName(context, WidgetReceiver::class.java)
        val info = AppWidgetProviderInfo().apply { this.provider = provider }
        val shadow = shadowOf(manager)
        shadow.addInstalledProvider(info)
        shadow.addInstalledProvidersForProfile(
            UserHandle.getUserHandleForUid(Process.myUid()),
            info
        )
        shadow.bindAppWidgetId(42, provider)

        // The binding the launcher would see: one id, the right provider.
        org.junit.Assert.assertArrayEquals(intArrayOf(42), manager.getAppWidgetIds(provider))
        kotlinx.coroutines.test.runTest {
            val glanceIds = androidx.glance.appwidget.GlanceAppWidgetManager(context)
                .getGlanceIds(LandPointWidget::class.java)
            assertEquals("Glance must resolve the bound widget to a glance id", 1, glanceIds.size)
        }
    }

    @Test
    fun `manifest registers the widget provider with the system`() {
        val info = context.packageManager.getReceiverInfo(
            ComponentName(context, WidgetReceiver::class.java),
            android.content.pm.PackageManager.GET_META_DATA
        )
        assertNotNull(info)
        val widgetInfo = info.metaData.getInt("android.appwidget.provider")
        assertEquals("the receiver must point at the widget provider xml", R.xml.landpoint_widget_info, widgetInfo)
    }

    @Test
    fun `tap-to-add intent carries the add contract`() {
        val intent = LandPointWidget.tapToAddIntent(context)
        assertEquals(MainActivity.ACTION_WIDGET_ADD_PARCEL, intent.action)
        assertEquals(MainActivity::class.java.name, intent.component!!.className)
        assertTrue(intent.getBooleanExtra(MainActivity.EXTRA_OPEN_ADD_ON_START, false))
    }

    @Test
    fun `count text is pluralised correctly in both locales`() {
        val inContext = context.createConfigurationContext(
            android.content.res.Configuration().apply {
                setLocale(java.util.Locale("in"))
            }
        )
        // English: one, other, and the zero case (zero takes the plural branch).
        assertEquals("1 parcel saved", context.resources.getQuantityString(R.plurals.widget_count, 1, 1))
        assertEquals("2 parcels saved", context.resources.getQuantityString(R.plurals.widget_count, 2, 2))
        assertEquals("0 parcels saved", context.resources.getQuantityString(R.plurals.widget_count, 0, 0))
        // Indonesian: no plural distinction, one string for every count.
        assertEquals("1 bidang tersimpan", inContext.resources.getQuantityString(R.plurals.widget_count, 1, 1))
        assertEquals("2 bidang tersimpan", inContext.resources.getQuantityString(R.plurals.widget_count, 2, 2))
        assertEquals("0 bidang tersimpan", inContext.resources.getQuantityString(R.plurals.widget_count, 0, 0))
    }
}
