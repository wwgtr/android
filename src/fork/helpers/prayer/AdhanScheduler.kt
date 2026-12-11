package desu.inugram.helpers.prayer

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import desu.inugram.helpers.prayer.PrayerTimes.Slot
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog

object AdhanScheduler {
    const val ACTION_FIRE = "desu.inugram.ADHAN_FIRE"
    const val EXTRA_SLOT = "slot"
    const val EXTRA_AT = "at"
    private const val REQUEST_CODE = 0x4144

    private fun alarmManager(context: Context): AlarmManager? =
        context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager

    private fun pendingIntent(context: Context, slot: Slot?, at: Long, mutableFlagOnly: Boolean = false): PendingIntent? {
        val intent = Intent(context, AdhanReceiver::class.java).setAction(ACTION_FIRE)
        if (slot != null) {
            intent.putExtra(EXTRA_SLOT, slot.name)
            intent.putExtra(EXTRA_AT, at)
        }
        var flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        if (mutableFlagOnly) flags = PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(context, REQUEST_CODE, intent, flags)
    }

    @JvmStatic
    fun reschedule() {
        val context = ApplicationLoader.applicationContext ?: return
        cancel(context)
        // entiny: the daily hadith rides on the same prayer-time refresh, and cancels itself when prayer times go off
        desu.inugram.helpers.hadith.HadithScheduler.reschedule()
        if (!PrayerHelper.isEnabled()) return
        val next = PrayerHelper.nextUpcoming() ?: return
        val manager = alarmManager(context) ?: return
        val pi = pendingIntent(context, next.slot, next.atMillis) ?: return
        try {
            if (canScheduleExact(manager)) {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.alarmMillis, pi)
            } else {
                // entiny: without the exact-alarm permission android may delay the call to prayer by minutes
                manager.setWindow(AlarmManager.RTC_WAKEUP, next.alarmMillis, 60_000L, pi)
            }
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    @JvmStatic
    fun canScheduleExact(manager: AlarmManager? = alarmManager(ApplicationLoader.applicationContext)): Boolean {
        if (manager == null) return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) manager.canScheduleExactAlarms() else true
    }

    private fun cancel(context: Context) {
        val manager = alarmManager(context) ?: return
        val existing = pendingIntent(context, null, 0L, mutableFlagOnly = true) ?: return
        try {
            manager.cancel(existing)
            existing.cancel()
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }
}
