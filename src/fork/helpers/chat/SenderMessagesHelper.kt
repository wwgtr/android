package desu.inugram.helpers.chat

import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC

// entiny: one search call per page, the server filters by sender so nothing is scanned on the device
object SenderMessagesHelper {
    const val PAGE_SIZE = 40

    const val FILTER_ALL = 0
    const val FILTER_PHOTO_VIDEO = 1
    const val FILTER_DOCUMENTS = 2
    const val FILTER_LINKS = 3
    const val FILTER_VOICE = 4

    data class Page(val messages: List<MessageObject>, val nextOffsetId: Int, val exhausted: Boolean)

    fun filterOf(kind: Int): TLRPC.MessagesFilter = when (kind) {
        FILTER_PHOTO_VIDEO -> TLRPC.TL_inputMessagesFilterPhotoVideo()
        FILTER_DOCUMENTS -> TLRPC.TL_inputMessagesFilterDocument()
        FILTER_LINKS -> TLRPC.TL_inputMessagesFilterUrl()
        FILTER_VOICE -> TLRPC.TL_inputMessagesFilterVoice()
        else -> TLRPC.TL_inputMessagesFilterEmpty()
    }

    @JvmStatic
    fun load(account: Int, dialogId: Long, senderId: Long, kind: Int, query: String, offsetId: Int, onResult: (Page?) -> Unit) {
        val controller = MessagesController.getInstance(account)
        if (controller == null) {
            onResult(null)
            return
        }
        val peer = controller.getInputPeer(dialogId)
        val from = controller.getInputPeer(senderId)
        if (peer == null || from == null) {
            onResult(null)
            return
        }
        val request = TLRPC.TL_messages_search()
        request.peer = peer
        request.q = query
        request.from_id = from
        request.flags = request.flags or 1
        request.filter = filterOf(kind)
        request.limit = PAGE_SIZE
        request.offset_id = offsetId
        ConnectionsManager.getInstance(account).sendRequest(request) { response, _ ->
            val messages = response as? TLRPC.messages_Messages
            if (messages == null) {
                AndroidUtilities.runOnUIThread { onResult(null) }
                return@sendRequest
            }
            controller.putUsers(messages.users, false)
            controller.putChats(messages.chats, false)
            val objects = messages.messages.map { MessageObject(account, it, true, true) }
            val last = objects.lastOrNull()?.id ?: 0
            AndroidUtilities.runOnUIThread {
                onResult(Page(objects, last, objects.size < PAGE_SIZE))
            }
        }
    }

    @JvmStatic
    fun countFilters(): Int = 5
}
