package desu.inugram.helpers.tools

import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.SendMessagesHelper
import org.telegram.messenger.UserConfig
import org.telegram.messenger.UserObject
import org.telegram.tgnet.TLRPC

// entiny: greets people who join the chosen groups; {name} becomes the newcomer's first name
object WelcomeHelper {
    private val recent = HashMap<String, Long>()

    @JvmStatic
    fun onNewMessage(message: MessageObject, account: Int) {
        if (!InuConfig.WELCOME_MEMBERS.value) return
        val template = InuConfig.WELCOME_TEXT.value.trim()
        if (template.isEmpty()) return
        val dialogId = message.dialogId
        if (dialogId >= 0 || !InuConfig.WELCOME_CHATS.value.contains(dialogId.toString())) return
        val action = message.messageOwner?.action ?: return
        val users: List<Long> = when (action) {
            is TLRPC.TL_messageActionChatAddUser -> action.users
            is TLRPC.TL_messageActionChatJoinedByLink, is TLRPC.TL_messageActionChatJoinedByRequest -> listOf(message.fromChatId)
            else -> return
        }
        val self = UserConfig.getInstance(account).clientUserId
        val controller = MessagesController.getInstance(account)
        val names = users.filter { it > 0 && it != self }.mapNotNull { controller.getUser(it) }
            .filter { !it.bot }.map { UserObject.getFirstName(it) }
        if (names.isEmpty()) return
        val now = System.currentTimeMillis()
        synchronized(recent) {
            val key = "$account:$dialogId"
            if (now - (recent[key] ?: 0L) < 10_000L) return
            recent[key] = now
        }
        val text = template.replace("{name}", names.joinToString("، "))
        AndroidUtilities.runOnUIThread {
            SendMessagesHelper.getInstance(account).sendMessage(SendMessagesHelper.SendMessageParams.of(text, dialogId))
        }
    }
}
