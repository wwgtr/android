package desu.inugram.helpers.tools

import desu.inugram.InuConfig
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserObject
import org.telegram.tgnet.TLRPC
import org.telegram.tgnet.tl.TL_update

// entiny: a notification when a watched person comes online, at most once every fifteen minutes each
object OnlineWatchHelper {
    private const val GAP_MS = 15L * 60 * 1000
    private val lastOnline = HashMap<Long, Long>()

    @JvmStatic
    fun onStatusUpdate(update: TL_update.TL_updateUserStatus, account: Int) {
        if (!InuConfig.ONLINE_WATCH.value) return
        val userId = update.user_id
        if (!InuConfig.ONLINE_WATCH_USERS.value.contains(userId.toString())) return
        if (update.status !is TLRPC.TL_userStatusOnline) return
        val now = System.currentTimeMillis()
        synchronized(lastOnline) {
            if (now - (lastOnline[userId] ?: 0L) < GAP_MS) return
            lastOnline[userId] = now
        }
        val user = MessagesController.getInstance(account).getUser(userId) ?: return
        ToolsNotifier.post(
            ToolsNotifier.CHANNEL_TOOLS, R.string.InuToolsChannel, "online_$userId",
            UserObject.getUserName(user), LocaleController.getString(R.string.InuOnlineWatchNow), userId, account,
        )
    }
}
