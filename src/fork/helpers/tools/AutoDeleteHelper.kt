package desu.inugram.helpers.tools

import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.MessagesController
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC

// entiny: deletes your own messages older than the set days in the chosen chats, at most every six hours
object AutoDeleteHelper {
    private const val INTERVAL_MS = 6L * 60 * 60 * 1000
    private const val BATCH = 100

    fun maybeRun(force: Boolean = false) {
        if (!InuConfig.AUTO_DELETE_MINE.value) return
        val chats = InuConfig.AUTO_DELETE_CHATS.value.mapNotNull { it.toLongOrNull() }
        if (chats.isEmpty()) return
        val now = System.currentTimeMillis()
        if (!force && now - InuConfig.AUTO_DELETE_LAST_RUN.value < INTERVAL_MS) return
        InuConfig.AUTO_DELETE_LAST_RUN.value = now
        val account = UserConfig.selectedAccount
        val maxDate = (now / 1000L - InuConfig.AUTO_DELETE_DAYS.value.coerceIn(1, 365) * 86_400L).toInt()
        for (dialogId in chats) purge(account, dialogId, maxDate)
    }

    private fun purge(account: Int, dialogId: Long, maxDate: Int) {
        val controller = MessagesController.getInstance(account)
        val peer = controller.getInputPeer(dialogId) ?: return
        val request = TLRPC.TL_messages_search().apply {
            this.peer = peer
            q = ""
            from_id = TLRPC.TL_inputPeerSelf()
            filter = TLRPC.TL_inputMessagesFilterEmpty()
            this.max_date = maxDate
            limit = BATCH
        }
        ConnectionsManager.getInstance(account).sendRequest(request) { response, _ ->
            val result = response as? TLRPC.messages_Messages ?: return@sendRequest
            val ids = ArrayList<Int>()
            for (m in result.messages) if (m.out && m.date <= maxDate && m.action == null) ids.add(m.id)
            if (ids.isEmpty()) return@sendRequest
            AndroidUtilities.runOnUIThread {
                controller.deleteMessages(ids, null, null, dialogId, 0, true, 0)
            }
        }
    }
}
