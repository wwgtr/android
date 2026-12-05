package desu.inugram.helpers.prayer

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import desu.inugram.InuConfig
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.LaunchActivity

// entiny: home screen widget with the next prayer, its time, the minutes left and today's hijri date; refreshed by the system and whenever the app opens
class PrayerWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) manager.updateAppWidget(id, build(context))
    }

    companion object {
        @JvmStatic
        fun refresh() {
            val context = ApplicationLoader.applicationContext ?: return
            try {
                val manager = AppWidgetManager.getInstance(context)
                val ids = manager.getAppWidgetIds(ComponentName(context, PrayerWidgetProvider::class.java))
                if (ids.isNotEmpty()) for (id in ids) manager.updateAppWidget(id, build(context))
            } catch (e: Throwable) {
                FileLog.e(e)
            }
        }

        private fun build(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.inu_prayer_widget)
            val next = runCatching { PrayerHelper.nextUpcoming() }.getOrNull()
            if (next == null) {
                views.setTextViewText(R.id.inu_widget_title, LocaleController.getString(R.string.InuPrayerTimes))
                views.setTextViewText(R.id.inu_widget_time, "—")
                views.setTextViewText(R.id.inu_widget_left, LocaleController.getString(R.string.InuWidgetNoLocation))
            } else {
                views.setTextViewText(R.id.inu_widget_title, LocaleController.getString(PrayerHelper.titleRes(next.slot)))
                val cal = java.util.Calendar.getInstance().apply { timeInMillis = next.atMillis }
                views.setTextViewText(R.id.inu_widget_time, PrayerHelper.formatClock(cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)))
                val minutes = ((next.atMillis - System.currentTimeMillis()) / 60_000L).coerceAtLeast(0)
                val left = LocaleController.formatString(R.string.InuWidgetLeft, minutes / 60, minutes % 60)
                views.setTextViewText(R.id.inu_widget_left, if (PrayerHelper.useArabicNumerals()) PrayerHelper.arabicDigits(left) else left)
            }
            val hijri = HijriDate.format(HijriDate.today(InuConfig.HIJRI_ADJUST.value), LocaleController.isRTL)
            views.setTextViewText(R.id.inu_widget_hijri, if (PrayerHelper.useArabicNumerals()) PrayerHelper.arabicDigits(hijri) else hijri)
            val open = PendingIntent.getActivity(context, 7702, Intent(context, LaunchActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            views.setOnClickPendingIntent(R.id.inu_widget_root, open)
            return views
        }
    }
}
