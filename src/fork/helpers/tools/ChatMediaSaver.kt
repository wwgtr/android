package desu.inugram.helpers.tools

import desu.inugram.InuConfig
import org.telegram.messenger.AccountInstance
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.BulletinFactory

// entiny: collects the latest photos and videos of a chat page by page, then hands them to the stock multi-save
object ChatMediaSaver {
    private const val PAGE = 100
    private const val MAX_ITEMS = 300

    fun isAvailable(): Boolean = InuConfig.SAVE_CHAT_MEDIA.value

    fun start(activity: ChatActivity) {
        val account = activity.currentAccount
        val dialogId = activity.dialogId
        val controller = MessagesController.getInstance(account)
        val peer = controller.getInputPeer(dialogId) ?: return
        BulletinFactory.of(activity).createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.InuSaveChatMediaCollecting)).show()
        val collected = ArrayList<MessageObject>()
        fun page(offsetId: Int) {
            val request = TLRPC.TL_messages_search().apply {
                this.peer = peer
                q = ""
                filter = TLRPC.TL_inputMessagesFilterPhotoVideo()
                offset_id = offsetId
                limit = PAGE
            }
            ConnectionsManager.getInstance(account).sendRequest(request) { response, _ ->
                val result = response as? TLRPC.messages_Messages
                AndroidUtilities.runOnUIThread {
                    if (result != null) {
                        controller.putUsers(result.users, false)
                        controller.putChats(result.chats, false)
                        for (m in result.messages) collected.add(MessageObject(account, m, false, true))
                    }
                    val last = result?.messages?.lastOrNull()
                    if (result != null && result.messages.size >= PAGE && collected.size < MAX_ITEMS && last != null) {
                        page(last.id)
                    } else {
                        finish(activity, collected)
                    }
                }
            }
        }
        page(0)
    }

    private fun finish(activity: ChatActivity, items: ArrayList<MessageObject>) {
        val context = activity.parentActivity ?: return
        if (items.isEmpty()) {
            BulletinFactory.of(activity).createSimpleBulletin(R.raw.info, LocaleController.getString(R.string.InuSaveChatMediaEmpty)).show()
            return
        }
        MediaController.saveFilesFromMessages(context, AccountInstance.getInstance(activity.currentAccount), items) { count ->
            if (count > 0) BulletinFactory.of(activity).createSimpleBulletin(R.raw.done, LocaleController.formatString(R.string.InuSaveChatMediaDone, count)).show()
        }
    }
}
