package desu.inugram.helpers.dialogs

import android.os.Bundle
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import desu.inugram.InuConfig
import desu.inugram.helpers.identity.DevIdentity
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.ui.Cells.DialogCell
import org.telegram.ui.ChatActivity
import org.telegram.ui.DialogsActivity

// entiny: the owner's channel is pinned to the very top of the chat list for everyone, even without a subscription; its username comes from the native identity, so a resource or smali edit cannot swap it, and the switch to turn it off appears only on the owner's own device
object PromoChannelHelper {
    // entiny: resolved channel dialog id per account (negative), 0 means not resolved yet
    private val resolvedId = java.util.concurrent.ConcurrentHashMap<Int, Long>()
    private val resolving = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<Int, Boolean>())

    class PromoDialog(account: Int, dialogId: Long) : DialogEntriesHelper.Entry(account, "promo:$account:$dialogId") {
        init {
            id = dialogId
            pinned = true
            // entiny: sorts the promo row above any other extra entry, so it is always first
            last_message_date = Int.MAX_VALUE
        }

        override fun isForum(): Boolean = MessagesController.getInstance(account).isForum(id)

        override fun bind(cell: DialogCell, dialogsType: Int, folderId: Int) {
            cell.inu_setEntry(this, false)
            cell.setDialog(this, dialogsType, folderId)
        }

        override fun onClick(fragment: DialogsActivity, adapter: RecyclerView.Adapter<*>, view: View) {
            open(fragment, id)
        }

        override fun onLongClick(fragment: DialogsActivity, adapter: RecyclerView.Adapter<*>, view: View) {
            // entiny: no remove/unpin menu, the row is not meant to be dismissed from the list
        }
    }

    @JvmStatic
    fun getDialogs(account: Int, dialogsType: Int, folderId: Int, onlySelect: Boolean): List<DialogEntriesHelper.Entry> {
        if (!InuConfig.PROMO_CHANNEL_PIN.value || folderId != 0 || onlySelect) return emptyList()
        if (dialogsType != DialogsActivity.DIALOGS_TYPE_DEFAULT) return emptyList()
        val username = DevIdentity.updatesChannel()
        if (username.isEmpty()) return emptyList()
        val controller = MessagesController.getInstance(account)
        if (!controller.dialogsLoaded) return emptyList()
        val dialogId = resolvedId[account] ?: 0L
        if (dialogId == 0L) {
            resolve(account, username)
            return emptyList()
        }
        // entiny: a subscriber already has the channel as a real dialog, so a synthetic copy would duplicate it
        if (controller.dialogs_dict.indexOfKey(dialogId) >= 0) return emptyList()
        if (controller.getChat(-dialogId) == null) {
            resolve(account, username)
            return emptyList()
        }
        return listOf(PromoDialog(account, dialogId))
    }

    private fun resolve(account: Int, username: String) {
        if (!resolving.add(account)) return
        MessagesController.getInstance(account).userNameResolver.resolve(username, null, true) { peerId ->
            resolving.remove(account)
            // entiny: a channel resolves to a negative peer id; a user or an empty result is ignored
            if (peerId != null && peerId < 0L) {
                resolvedId[account] = peerId
                AndroidUtilities.runOnUIThread {
                    NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.dialogsNeedReload)
                }
            }
        }
    }

    private fun open(fragment: DialogsActivity, dialogId: Long) {
        val args = Bundle()
        args.putLong("chat_id", -dialogId)
        val controller = MessagesController.getInstance(fragment.currentAccount)
        if (!controller.checkCanOpenChat(args, fragment)) return
        val chatActivity = ChatActivity(args)
        chatActivity.setCurrentAccount(fragment.currentAccount)
        fragment.presentFragment(chatActivity)
    }

    internal fun resetSlot(account: Int) {
        resolvedId.remove(account)
        resolving.remove(account)
    }
}
