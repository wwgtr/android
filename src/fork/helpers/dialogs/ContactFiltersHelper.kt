package desu.inugram.helpers.dialogs

import desu.inugram.InuConfig
import org.telegram.messenger.MessagesController
import org.telegram.messenger.UserObject
import org.telegram.tgnet.TLRPC

// entiny: one data-layer filter for the contact and dialog lists beats a check in every cell
object ContactFiltersHelper {

    @JvmStatic
    fun isDeletedAccount(user: TLRPC.User?): Boolean = user != null && user.deleted

    @JvmStatic
    fun isBlocked(account: Int, peerId: Long): Boolean {
        val controller = MessagesController.getInstance(account) ?: return false
        return controller.blockePeers.indexOfKey(peerId) >= 0
    }

    // entiny: the server never says the other side blocked us, only a failed common action hints at it
    @JvmStatic
    fun isMutuallyBlocked(account: Int, user: TLRPC.User?): Boolean {
        if (user == null) return false
        if (!isBlocked(account, user.id)) return false
        return user.flags and USER_FLAG_STATUS == 0 && !user.contact && !user.mutual_contact
    }

    @JvmStatic
    fun hides(account: Int, user: TLRPC.User?): Boolean {
        if (user == null) return false
        if (UserObject.isUserSelf(user)) return false
        if (InuConfig.FILTER_DELETED_ACCOUNTS.value && isDeletedAccount(user)) return true
        if (InuConfig.FILTER_BLOCKED_CONTACTS.value && isBlocked(account, user.id)) return true
        return false
    }

    @JvmStatic
    fun filterContacts(account: Int, list: MutableList<TLRPC.TL_contact>) {
        if (!InuConfig.FILTER_DELETED_ACCOUNTS.value && !InuConfig.FILTER_BLOCKED_CONTACTS.value) return
        val controller = MessagesController.getInstance(account) ?: return
        list.removeAll { hides(account, controller.getUser(it.user_id)) }
    }

    @JvmStatic
    fun filterDialogs(account: Int, dialogs: MutableList<TLRPC.Dialog>) {
        if (!InuConfig.FILTER_DELETED_ACCOUNTS.value) return
        val controller = MessagesController.getInstance(account) ?: return
        dialogs.removeAll { dialog ->
            val id = dialog.id
            if (id <= 0) false else isDeletedAccount(controller.getUser(id))
        }
    }

    @JvmStatic
    fun countHidden(account: Int): Int {
        val controller = MessagesController.getInstance(account) ?: return 0
        val contacts = org.telegram.messenger.ContactsController.getInstance(account)?.contacts ?: return 0
        return contacts.count { hides(account, controller.getUser(it.user_id)) }
    }

    private const val USER_FLAG_STATUS = 4
}
