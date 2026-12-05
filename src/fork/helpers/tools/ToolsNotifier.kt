package desu.inugram.helpers.tools

import android.Manifest
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import desu.inugram.helpers.NotificationsHelper
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import org.telegram.ui.LaunchActivity

// entiny: one local notification path for the tools features; a dialog id opens that chat on tap
object ToolsNotifier {
    const val CHANNEL_TOOLS = "inu_tools"
    const val CHANNEL_ISLAMIC = "inu_islamic"

    @JvmStatic
    fun post(channel: String, channelNameRes: Int, key: String, title: CharSequence, text: CharSequence, dialogId: Long = 0L, account: Int = UserConfig.selectedAccount) {
        val context = ApplicationLoader.applicationContext ?: return
        if (Build.VERSION.SDK_INT >= 33 &&
            ActivityCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        try {
            val manager = NotificationManagerCompat.from(context)
            manager.createNotificationChannel(
                NotificationChannelCompat.Builder(channel, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                    .setName(LocaleController.getString(channelNameRes))
                    .build(),
            )
            val open = Intent(context, LaunchActivity::class.java).apply {
                if (dialogId != 0L) {
                    action = "com.tmessages.openchat" + Utilities.random.nextLong()
                    if (dialogId > 0) putExtra("userId", dialogId) else putExtra("chatId", -dialogId)
                    putExtra("currentAccount", account)
                }
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val content = PendingIntent.getActivity(context, key.hashCode(), open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val notification = NotificationCompat.Builder(context, channel)
                .setSmallIcon(NotificationsHelper.smallIconRes())
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true)
                .setContentIntent(content)
                .build()
            manager.notify(key.hashCode(), notification)
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }
}
