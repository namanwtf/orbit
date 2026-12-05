package org.orbitmaps.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import org.orbitmaps.app.MainActivity
import org.orbitmaps.app.R
import org.orbitmaps.app.drive.LaunchAction
import org.orbitmaps.app.drive.LaunchRouting
import org.orbitmaps.app.places.PlacesStore
import java.io.File
import kotlin.concurrent.thread

/**
 * The home-screen widget: Home, Work and Drive buttons. A tap is an explicit
 * intent into [MainActivity] carrying a [LaunchAction]; the app does the
 * routing. No periodic updates (`updatePeriodMillis` is 0): the widget is
 * redrawn when it is added, when the phone restarts, and by the app when Home
 * or Work change ([refresh]). It never computes a route or a travel time.
 */
class DriveWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        // Home and Work are in the places file; read it off the main thread (the receiver stays alive for it).
        val pending = goAsync()
        thread(name = "orbit-widget") {
            try {
                val data = runCatching { PlacesStore(File(context.filesDir, "places")).load().data }.getOrNull()
                push(context, manager, ids, WidgetLabels.of(data))
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        /** Redraw every placed widget with [labels] (called by the app when Home or Work change). */
        fun refresh(context: Context, labels: WidgetLabels) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, DriveWidgetProvider::class.java))
            if (ids.isNotEmpty()) push(context, manager, ids, labels)
        }

        private fun push(context: Context, manager: AppWidgetManager, ids: IntArray, labels: WidgetLabels) {
            val views = RemoteViews(context.packageName, R.layout.widget_drive)
            views.setTextViewText(R.id.widget_home_title, labels.homeTitle)
            views.setTextViewText(R.id.widget_home_sub, labels.homeSubtitle)
            views.setTextViewText(R.id.widget_work_title, labels.workTitle)
            views.setTextViewText(R.id.widget_work_sub, labels.workSubtitle)
            views.setTextViewText(R.id.widget_drive_title, labels.driveTitle)
            views.setTextViewText(R.id.widget_drive_sub, labels.driveSubtitle)
            views.setContentDescription(R.id.widget_home, labels.homeDescription())
            views.setContentDescription(R.id.widget_work, labels.workDescription())
            views.setContentDescription(R.id.widget_drive, "Drive without a destination")
            views.setOnClickPendingIntent(R.id.widget_home, launch(context, LaunchAction.NAVIGATE_HOME))
            views.setOnClickPendingIntent(R.id.widget_work, launch(context, LaunchAction.NAVIGATE_WORK))
            views.setOnClickPendingIntent(R.id.widget_drive, launch(context, LaunchAction.DRIVE))
            manager.updateAppWidget(ids, views)
        }

        /** The explicit intent into the app for [action]; one pending intent per action. */
        fun launch(context: Context, action: LaunchAction): PendingIntent = PendingIntent.getActivity(
            context,
            action.ordinal,
            Intent().setClassName(context, LaunchRouting.ENTRY_CLASS).setAction(action.intentAction),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
