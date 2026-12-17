package com.gantilo.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.util.Log
import android.widget.RemoteViews

/**
 * Home-screen widget: shows the latest push summary (unread count + last
 * notification). Refreshed when a push arrives or the app syncs — no polling.
 */
class GantiWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (appWidgetId in appWidgetIds) {
            updateWidget(context, appWidgetManager, appWidgetId)
        }
    }

    companion object {
        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, GantiWidgetProvider::class.java))
            for (id in ids) updateWidget(context, manager, id)
        }

        fun updateWidget(context: Context, manager: AppWidgetManager, appWidgetId: Int) {
            try {
                val prefs = DeviceSync.prefs(context)
                val title = prefs.getString("widget_title", null) ?: "Bugün yeni bildirim yok"
                val body = prefs.getString("widget_body", null) ?: "Görevlerini görmek için dokun"
                val unread = prefs.getInt("widget_unread", 0)

                val views = RemoteViews(context.packageName, R.layout.widget_gantilo)
                val bitmap = WidgetRenderer.render(context, title, body, unread)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    // Shared-memory bitmap path: avoids the ~1MB Binder limit
                    // that can silently reject large widget bitmaps.
                    views.setBitmap(R.id.widget_image, "setImageBitmap", bitmap)
                } else {
                    val scaled = Bitmap.createScaledBitmap(bitmap, 640, 356, true)
                    views.setImageViewBitmap(R.id.widget_image, scaled)
                }

                val openIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                }
                val pendingIntent = PendingIntent.getActivity(
                    context,
                    0,
                    openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                views.setOnClickPendingIntent(R.id.widget_root, pendingIntent)
                manager.updateAppWidget(appWidgetId, views)
            } catch (err: Exception) {
                Log.w("GantiloWidget", "Widget güncellenemedi", err)
            }
        }
    }
}
