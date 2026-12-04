package desu.inugram.helpers.chat

import desu.inugram.InuConfig
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC

// entiny: reacting to every post in a busy channel earns a floodwait, so sends are spaced and capped
object AutoReactionHelper {
    private const val MIN_GAP_MS = 1_500L
    private const val MAX_PER_MINUTE = 20

    private val recent = ArrayDeque<Long>()

    @Volatile
    private var lastSentAt = 0L

    @JvmStatic
    fun onNewMessage(message: MessageObject, account: Int) {
        if (!InuConfig.AUTO_REACTION.value) return
        val emoji = InuConfig.AUTO_REACTION_EMOJI.value
        if (emoji.isEmpty()) return
        if (message.isOutOwner) return
        val dialogId = message.dialogId
        if (!targets().contains(dialogId)) return
        val messageId = message.id
        if (messageId <= 0) return
        if (!allow()) return
        send(account, dialogId, messageId, emoji)
    }

    private fun targets(): Set<Long> =
        InuConfig.AUTO_REACTION_CHATS.value.mapNotNullTo(HashSet()) { it.toLongOrNull() }

    @JvmStatic
    fun isTarget(dialogId: Long): Boolean = targets().contains(dialogId)

    @JvmStatic
    fun toggleTarget(dialogId: Long): Boolean {
        val next = InuConfig.AUTO_REACTION_CHATS.value.toHashSet()
        val key = dialogId.toString()
        val added = if (next.contains(key)) {
            next.remove(key); false
        } else {
            next.add(key); true
        }
        InuConfig.AUTO_REACTION_CHATS.value = next
        return added
    }

    @Synchronized
    private fun allow(): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastSentAt < MIN_GAP_MS) return false
        while (recent.isNotEmpty() && now - recent.first() > 60_000L) recent.removeFirst()
        if (recent.size >= MAX_PER_MINUTE) return false
        recent.addLast(now)
        lastSentAt = now
        return true
    }

    private fun send(account: Int, dialogId: Long, messageId: Int, emoji: String) {
        val controller = MessagesController.getInstance(account) ?: return
        if (!UserConfig.getInstance(account).isClientActivated) return
        val peer = controller.getInputPeer(dialogId) ?: return
        val request = TLRPC.TL_messages_sendReaction()
        request.peer = peer
        request.msg_id = messageId
        request.reaction.add(TLRPC.TL_reactionEmoji().also { it.emoticon = emoji })
        request.flags = request.flags or 1
        ConnectionsManager.getInstance(account).sendRequest(request) { _, _ -> }
    }
}
