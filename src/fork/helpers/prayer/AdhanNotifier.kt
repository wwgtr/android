package desu.inugram.helpers.prayer

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import desu.inugram.InuConfig
import desu.inugram.helpers.NotificationsHelper
import desu.inugram.helpers.prayer.PrayerTimes.Slot
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.LaunchActivity

object AdhanNotifier {
    const val SOUND_SILENT = 0
    const val SOUND_DEFAULT = 1
    const val SOUND_CUSTOM = 2

    private const val CHANNEL_ID = "inu_prayer"
    private const val NOTIFICATION_ID = 0x4144

    @Volatile
    private var player: MediaPlayer? = null

    fun fire(context: Context, slot: Slot, atMillis: Long) {
        // entiny: the imsak alarm only exists in ramadan, where it is the suhoor call
        val title = LocaleController.getString(if (slot == Slot.IMSAK) R.string.InuPrayerSuhoor else PrayerHelper.titleRes(slot))
        val inApp = !ApplicationLoader.mainInterfacePaused
        if (inApp && InuConfig.PRAYER_IN_APP.value) showBulletin(title, atMillis)
        if (!InuConfig.PRAYER_SYSTEM.value) {
            if (!inApp || !InuConfig.PRAYER_IN_APP.value) return
            if (InuConfig.PRAYER_SOUND.value == SOUND_CUSTOM) playCustom(context, slot)
            return
        }
        // entiny: a foreground bulletin already told the user, so the tray copy stays quiet
        val quiet = inApp && InuConfig.PRAYER_IN_APP.value
        notify(context, title, atMillis, quiet, slot)
    }

    private fun showBulletin(title: String, atMillis: Long) {
        AndroidUtilities.runOnUIThread {
            try {
                if (LaunchActivity.instance == null) return@runOnUIThread
                BulletinFactory.global()
                    .createSimpleBulletin(R.raw.chats_infotip, title, subtitle(atMillis))
                    .show()
            } catch (e: Throwable) {
                FileLog.e(e)
            }
        }
    }

    private fun subtitle(atMillis: Long): String {
        val minutes = if (atMillis > 0) {
            val calendar = java.util.Calendar.getInstance().apply { timeInMillis = atMillis }
            calendar.get(java.util.Calendar.HOUR_OF_DAY) * 60 + calendar.get(java.util.Calendar.MINUTE)
        } else {
            -1
        }
        return PrayerHelper.formatClock(minutes)
    }

    private fun notify(context: Context, title: String, atMillis: Long, quiet: Boolean, slot: Slot) {
        try {
            val manager = NotificationManagerCompat.from(context)
            val mode = InuConfig.PRAYER_SOUND.value
            manager.createNotificationChannel(
                NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_HIGH)
                    .setName(LocaleController.getString(R.string.InuPrayerChannel))
                    .setVibrationEnabled(InuConfig.PRAYER_VIBRATE.value)
                    .setSound(if (mode == SOUND_DEFAULT) defaultSound() else null, null)
                    .build(),
            )
            val launch = Intent(context, LaunchActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val content = PendingIntent.getActivity(
                context, NOTIFICATION_ID, launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val builder = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(NotificationsHelper.smallIconRes())
                .setContentTitle(title)
                .setContentText(subtitle(atMillis))
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setContentIntent(content)
            if (quiet) builder.setSilent(true)
            if (ActivityCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
                manager.notify(NOTIFICATION_ID, builder.build())
            }
            if (!quiet && InuConfig.PRAYER_VIBRATE.value) vibrate(context)
            if (mode == SOUND_CUSTOM) playCustom(context, slot)
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    private fun defaultSound(): Uri? = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)

    private fun vibrate(context: Context) {
        try {
            val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(400, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(400)
            }
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    // entiny: a full call to prayer outlives a notification tone, so it runs on its own player
    // entiny: fajr can carry its own adhan, every other prayer falls back to the shared file
    private fun soundFor(slot: Slot): String {
        if (slot == Slot.FAJR) InuConfig.PRAYER_FAJR_SOUND_URI.value.takeIf { it.isNotEmpty() }?.let { return it }
        return InuConfig.PRAYER_SOUND_URI.value
    }

    private fun playCustom(context: Context, slot: Slot) {
        val raw = soundFor(slot)
        if (raw.isEmpty()) return
        stop()
        try {
            val created = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                setDataSource(context, Uri.parse(raw))
                setOnCompletionListener { stop() }
                setOnErrorListener { _, _, _ -> stop(); true }
                prepare()
                start()
            }
            player = created
        } catch (e: Throwable) {
            FileLog.e(e)
            stop()
        }
    }

    @JvmStatic
    fun stop() {
        val current = player ?: return
        player = null
        try {
            if (current.isPlaying) current.stop()
        } catch (e: Throwable) {
            FileLog.e(e)
        }
        try {
            current.release()
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    @JvmStatic
    fun isPlaying(): Boolean = player?.isPlaying == true
}
