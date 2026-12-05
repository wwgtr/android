package desu.inugram.helpers.chat

import android.Manifest
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import desu.inugram.helpers.NotificationsHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.ChatObject
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationsController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.messenger.UserObject
import org.telegram.messenger.Utilities
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.ui.LaunchActivity

// entiny: executor for word-filter event actions; one chat is not re-muted or re-archived on every message
object RuleActionHelper {
    private const val CHAT_COOLDOWN_MS = 30_000L
    private const val MAX_FORWARDS_PER_MINUTE = 20
    private const val CHANNEL_ID = "inu_keywords"

    private val lastChatAction = HashMap<String, Long>()
    private val recentForwards = ArrayDeque<Long>()
    private val seenMessages = object : LinkedHashMap<String, Boolean>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > 2_000
    }

    @JvmStatic
    fun run(account: Int, message: MessageObject, filter: RegexFilterHelper.FilterEntry) {
        val dialogId = message.dialogId
        val messageKey = "$account:$dialogId:${message.id}:${filter.id}"
        synchronized(seenMessages) {
            if (seenMessages.put(messageKey, true) != null) return
        }
        when (filter.action) {
            RegexFilterHelper.ACTION_MUTE, RegexFilterHelper.ACTION_ARCHIVE, RegexFilterHelper.ACTION_READ, RegexFilterHelper.ACTION_BLOCK_USER -> {
                val chatKey = "$account:$dialogId:${filter.action}"
                val now = System.currentTimeMillis()
                synchronized(lastChatAction) {
                    val previous = lastChatAction[chatKey]
                    if (previous != null && now - previous < CHAT_COOLDOWN_MS) return
                    lastChatAction[chatKey] = now
                }
                AndroidUtilities.runOnUIThread { chatAction(account, dialogId, message, filter.action) }
            }

            RegexFilterHelper.ACTION_FORWARD -> if (allowForward()) forwardToSaved(account, dialogId, message.id)
            RegexFilterHelper.ACTION_DELETE_ALL, RegexFilterHelper.ACTION_KICK -> AndroidUtilities.runOnUIThread { moderate(account, message, filter.action) }
            RegexFilterHelper.ACTION_NOTIFY -> AndroidUtilities.runOnUIThread { notifyKeyword(account, message, filter) }
        }
    }

    private fun chatAction(account: Int, dialogId: Long, message: MessageObject, action: Int) {
        val controller = MessagesController.getInstance(account) ?: return
        try {
            when (action) {
                RegexFilterHelper.ACTION_MUTE -> NotificationsController.getInstance(account)?.muteDialog(dialogId, 0L, true)
                RegexFilterHelper.ACTION_ARCHIVE -> controller.addDialogToFolder(dialogId, 1, 0, 0L)
                RegexFilterHelper.ACTION_READ -> controller.markDialogAsReadNow(dialogId, 0L)
                RegexFilterHelper.ACTION_BLOCK_USER -> blockSender(account, message)
            }
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    // entiny: blocking is account-wide on the server, so contacts, bots and yourself are never blocked by a word
    private fun blockSender(account: Int, message: MessageObject) {
        val fromId = message.fromChatId
        if (fromId <= 0) return
        if (fromId == UserConfig.getInstance(account).clientUserId) return
        val controller = MessagesController.getInstance(account) ?: return
        val user = controller.getUser(fromId) ?: return
        if (user.contact || user.bot || UserObject.isUserSelf(user)) return
        controller.blockPeer(fromId)
    }

    // entiny: moderation only runs in groups where you hold the right; your messages and admins' are left alone
    private fun moderate(account: Int, message: MessageObject, action: Int) {
        val dialogId = message.dialogId
        if (dialogId >= 0 || message.isOut) return
        val controller = MessagesController.getInstance(account) ?: return
        val chat = controller.getChat(-dialogId) ?: return
        val fromId = message.fromChatId
        if (fromId == UserConfig.getInstance(account).clientUserId) return
        try {
            if (ChatObject.canUserDoAdminAction(chat, ChatObject.ACTION_DELETE_MESSAGES)) {
                controller.deleteMessages(arrayListOf(message.id), null, null, dialogId, 0, true, 0)
            }
            if (action == RegexFilterHelper.ACTION_KICK && fromId > 0 && ChatObject.canBlockUsers(chat)) {
                val user = controller.getUser(fromId) ?: return
                if (user.bot) return
                if (ChatObject.isChannel(chat)) {
                    val request = TLRPC.TL_channels_editBanned().apply {
                        channel = controller.getInputChannel(chat.id)
                        participant = controller.getInputPeer(fromId)
                        banned_rights = TLRPC.TL_chatBannedRights().apply { view_messages = true; send_messages = true; send_media = true; send_stickers = true; send_gifs = true; send_games = true; send_inline = true; embed_links = true }
                    }
                    ConnectionsManager.getInstance(account).sendRequest(request) { response, _ ->
                        if (response is TLRPC.Updates) controller.processUpdates(response, false)
                    }
                } else {
                    val request = TLRPC.TL_messages_deleteChatUser().apply {
                        chat_id = chat.id
                        user_id = controller.getInputUser(fromId)
                    }
                    ConnectionsManager.getInstance(account).sendRequest(request) { response, _ ->
                        if (response is TLRPC.Updates) controller.processUpdates(response, false)
                    }
                }
            }
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    @Synchronized
    private fun allowForward(): Boolean {
        val now = System.currentTimeMillis()
        while (recentForwards.isNotEmpty() && now - recentForwards.first() > 60_000L) recentForwards.removeFirst()
        if (recentForwards.size >= MAX_FORWARDS_PER_MINUTE) return false
        recentForwards.addLast(now)
        return true
    }

    private fun forwardToSaved(account: Int, dialogId: Long, messageId: Int) {
        val controller = MessagesController.getInstance(account) ?: return
        val from = controller.getInputPeer(dialogId) ?: return
        val request = TLRPC.TL_messages_forwardMessages()
        request.from_peer = from
        request.to_peer = TLRPC.TL_inputPeerSelf()
        request.id.add(messageId)
        request.random_id.add(Utilities.random.nextLong())
        request.silent = true
        ConnectionsManager.getInstance(account).sendRequest(request) { response, _ ->
            if (response is TLRPC.Updates) controller.processUpdates(response, false)
        }
    }

    // entiny: a keyword alert rings even in a muted chat, that is the reason to set one
    private fun notifyKeyword(account: Int, message: MessageObject, filter: RegexFilterHelper.FilterEntry) {
        val context = ApplicationLoader.applicationContext ?: return
        if (ActivityCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            android.os.Build.VERSION.SDK_INT >= 33
        ) return
        try {
            val manager = NotificationManagerCompat.from(context)
            manager.createNotificationChannel(
                NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_HIGH)
                    .setName(LocaleController.getString(R.string.InuKeywordAlerts))
                    .build(),
            )
            val dialogId = message.dialogId
            val controller = MessagesController.getInstance(account)
            val chatTitle = if (dialogId > 0) controller?.getUser(dialogId)?.let { UserObject.getUserName(it) } else controller?.getChat(-dialogId)?.title
            val open = Intent(context, LaunchActivity::class.java).apply {
                action = "com.tmessages.openchat" + Utilities.random.nextLong()
                if (dialogId > 0) putExtra("userId", dialogId) else putExtra("chatId", -dialogId)
                putExtra("currentAccount", account)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val content = PendingIntent.getActivity(context, message.id, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val snippet = (message.messageText ?: message.caption)?.toString()?.take(200).orEmpty()
            val label = filter.name.ifEmpty { LocaleController.getString(R.string.InuKeywordAlerts) }
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(NotificationsHelper.smallIconRes())
                .setContentTitle("$label · ${chatTitle.orEmpty()}")
                .setContentText(snippet)
                .setStyle(NotificationCompat.BigTextStyle().bigText(snippet))
                .setAutoCancel(true)
                .setContentIntent(content)
                .build()
            manager.notify(("kw" + dialogId + message.id).hashCode(), notification)
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }
}
