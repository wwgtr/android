package desu.inugram.helpers.hadith

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import desu.inugram.InuConfig
import desu.inugram.helpers.NotificationsHelper
import desu.inugram.helpers.prayer.AdhanReceiver
import desu.inugram.helpers.prayer.AdhanScheduler
import desu.inugram.helpers.prayer.PrayerHelper
import desu.inugram.helpers.prayer.PrayerTimes.Slot
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.LaunchActivity
import java.util.concurrent.Executors

// entiny: schedules the daily hadith a fixed number of minutes before the chosen prayer, reusing the prayer alarm plumbing
object HadithScheduler {
    const val ACTION_FIRE = "desu.inugram.HADITH_FIRE"
    private const val REQUEST_CODE = 0x4845
    private const val CHANNEL_ID = "inu_hadith"
    private const val NOTIFICATION_ID = 0x4845
    private val worker = Executors.newSingleThreadExecutor()

    @JvmStatic
    fun isEnabled(): Boolean = InuConfig.DAILY_HADITH.value && PrayerHelper.isEnabled()

    private fun chosenSlot(): Slot {
        val ordinal = InuConfig.HADITH_SLOT.value
        return Slot.entries.getOrNull(ordinal)?.takeIf { it != Slot.SUNSET && it != Slot.MIDNIGHT } ?: Slot.FAJR
    }

    private fun alarmManager(context: Context): AlarmManager? =
        context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager

    private fun pendingIntent(context: Context, create: Boolean): PendingIntent? {
        val intent = Intent(context, AdhanReceiver::class.java).setAction(ACTION_FIRE)
        val flags = if (create) PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        else PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(context, REQUEST_CODE, intent, flags)
    }

    // entiny: the next moment that is leadMinutes before the chosen prayer and still in the future, looking at today then tomorrow
    private fun nextFireAt(): Long? {
        val slot = chosenSlot()
        val lead = InuConfig.HADITH_LEAD_MINUTES.value.coerceIn(0, 180) * 60_000L
        val now = System.currentTimeMillis()
        for (shift in 0..1) {
            val times = PrayerHelper.timesOn(shift) ?: continue
            val at = PrayerHelper.epochOf(shift, slot, times) ?: continue
            val fire = at - lead
            if (fire > now) return fire
        }
        return null
    }

    @JvmStatic
    fun reschedule() {
        val context = ApplicationLoader.applicationContext ?: return
        cancel(context)
        if (!isEnabled()) return
        val at = nextFireAt() ?: return
        val manager = alarmManager(context) ?: return
        val pi = pendingIntent(context, true) ?: return
        try {
            if (AdhanScheduler.canScheduleExact(manager)) {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            } else {
                manager.setWindow(AlarmManager.RTC_WAKEUP, at, 60_000L, pi)
            }
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    private fun cancel(context: Context) {
        val manager = alarmManager(context) ?: return
        val existing = pendingIntent(context, false) ?: return
        try {
            manager.cancel(existing)
            existing.cancel()
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    @JvmStatic
    fun onFire(context: Context) {
        worker.execute {
            try {
                val hadith = HadithHelper.fetch()
                if (hadith != null) notify(context, hadith)
            } catch (e: Throwable) {
                FileLog.e(e)
            } finally {
                // entiny: line up the next day even if today's fetch failed
                reschedule()
            }
        }
    }

    private fun notify(context: Context, hadith: HadithHelper.Hadith) {
        try {
            val manager = NotificationManagerCompat.from(context)
            manager.createNotificationChannel(
                NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                    .setName(LocaleController.getString(R.string.InuHadithChannel))
                    .build(),
            )
            val body = buildString {
                append(hadith.matn)
                hadith.sharh?.let { append("\n\n").append(LocaleController.getString(R.string.InuHadithSharh)).append(": ").append(it) }
                hadith.source?.let { append("\n\n").append(it) }
            }
            val launch = Intent(context, LaunchActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val content = PendingIntent.getActivity(
                context, NOTIFICATION_ID, launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(NotificationsHelper.smallIconRes())
                .setContentTitle(LocaleController.getString(R.string.InuHadithTitle))
                .setContentText(hadith.matn)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(content)
            if (ActivityCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
                manager.notify(NOTIFICATION_ID, builder.build())
            }
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }
}
