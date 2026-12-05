package desu.inugram.helpers.tools

import desu.inugram.InuConfig
import desu.inugram.helpers.InuPrefs
import desu.inugram.helpers.chat.QuickReplyHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.SendMessagesHelper
import org.telegram.messenger.UserConfig

// entiny: one away reply per private chat per cooldown, never to bots, yourself or service messages
object AwayReplyHelper {
    private val prefs by lazy { InuPrefs.of("inugram_away") }

    @JvmStatic
    fun onNewMessage(message: MessageObject, account: Int) {
        if (!InuConfig.AWAY_REPLY.value) return
        // entiny: during prayer quiet the away reply stays silent so two automatic answers never stack
        if (runCatching { desu.inugram.helpers.prayer.PrayerQuietHelper.isQuietNow() }.getOrDefault(false)) return
        val text = InuConfig.AWAY_TEXT.value.trim()
        if (text.isEmpty() || message.isOut || message.messageOwner?.action != null) return
        val dialogId = message.dialogId
        if (dialogId <= 0 || dialogId == UserConfig.getInstance(account).clientUserId) return
        val user = MessagesController.getInstance(account).getUser(dialogId) ?: return
        if (user.bot || user.self || user.support) return
        if (InuConfig.AWAY_SKIP_CONTACTS.value && user.contact) return
        val key = "$account:$dialogId"
        val now = System.currentTimeMillis()
        if (now - prefs.getLong(key, 0L) < InuConfig.AWAY_COOLDOWN_HOURS.value.coerceIn(1, 72) * 3_600_000L) return
        prefs.edit().putLong(key, now).apply()
        val body = QuickReplyHelper.expand(account, dialogId, text)
        AndroidUtilities.runOnUIThread {
            SendMessagesHelper.getInstance(account).sendMessage(SendMessagesHelper.SendMessageParams.of(body, dialogId))
        }
    }
}
