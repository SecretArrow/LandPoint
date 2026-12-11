package com.landpoint.app.widget

import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver

/**
 * The system's handle on the Phase 10 home-screen widget. A receiver is all
 * this needs to be: the count and the tap-to-add intent live on
 * [LandPointWidget], and the receiver's job is to point the framework at that
 * instance — the manifest registration (see AndroidManifest.xml) plus
 * landpoint_widget_info.xml decide when the framework calls it.
 */
class WidgetReceiver : GlanceAppWidgetReceiver() {

    override val glanceAppWidget: GlanceAppWidget = LandPointWidget()
}
