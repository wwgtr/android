package desu.inugram.helpers.dialogs

import androidx.core.content.edit
import desu.inugram.InuConfig
import desu.inugram.helpers.InuPrefs
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.DialogObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationsController
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.TLRPC
import desu.inugram.helpers.security.ChatLockHelper

// entiny: a manual hide outlives the next message, unlike the server-refused hides in HiddenDialogsHelper
object ManualHideHelper {
    private const val SERVICE_DIALOG = 777000L

    private val prefs by lazy {
        InuPrefs.of("inugram_manual_hide")
    }

    @Volatile
    private var cache: Map<Int, Set<Long>>? = null

    @JvmStatic
    fun isHidden(account: Int, dialogId: Long): Boolean {
        if (!InuConfig.MANUAL_HIDE.value) return false
        if (dialogId == SERVICE_DIALOG || DialogObject.isFolderDialogId(dialogId)) return false
        return hidden(account).contains(dialogId)
    }

    @JvmStatic
    fun isAnyHidden(account: Int): Boolean = InuConfig.MANUAL_HIDE.value && hidden(account).isNotEmpty()

    @JvmStatic
    fun count(account: Int): Int = hidden(account).size

    fun hidden(account: Int): Set<Long> {
        val loaded = cache ?: loadAll().also { cache = it }
        return loaded[account] ?: emptySet()
    }

    private fun loadAll(): Map<Int, Set<Long>> {
        val map = HashMap<Int, Set<Long>>()
        for (a in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            val stored = prefs.getStringSet("manualHidden$a", null) ?: continue
            map[a] = stored.mapNotNull { it.toLongOrNull() }.toHashSet()
        }
        return map
    }

    @JvmStatic
    fun toggle(account: Int, dialogId: Long): Boolean {
        val next = !isHidden(account, dialogId)
        setHidden(account, dialogId, next)
        return next
    }

    fun setHidden(account: Int, dialogId: Long, value: Boolean) {
        val set = hidden(account).toHashSet()
        if (value) set.add(dialogId) else set.remove(dialogId)
        prefs.edit { putStringSet("manualHidden$account", set.map(Long::toString).toHashSet()) }
        cache = null
        applyMute(account, dialogId, value)
        AndroidUtilities.runOnUIThread { MessagesController.getInstance(account)?.sortDialogs(null) }
    }

    @JvmStatic
    fun clear(account: Int) {
        for (dialogId in hidden(account)) applyMute(account, dialogId, false)
        prefs.edit { remove("manualHidden$account") }
        cache = null
        AndroidUtilities.runOnUIThread { MessagesController.getInstance(account)?.sortDialogs(null) }
    }

    // entiny: hiding a chat that keeps buzzing defeats the point, so the mute follows the hide
    private fun applyMute(account: Int, dialogId: Long, hide: Boolean) {
        if (!InuConfig.MANUAL_HIDE_MUTE.value) return
        AndroidUtilities.runOnUIThread {
            runCatching { NotificationsController.getInstance(account)?.muteDialog(dialogId, 0L, hide) }
        }
    }

    // entiny: called from getAllDialogs on every list pass, so both features return early when off
    @JvmStatic
    fun filterDialogs(account: Int, dialogs: ArrayList<TLRPC.Dialog>): ArrayList<TLRPC.Dialog> {
        val manual = InuConfig.MANUAL_HIDE.value && hidden(account).isNotEmpty()
        val locked = InuConfig.CHAT_LOCK.value && InuConfig.CHAT_LOCK_HIDE.value
        val focus = desu.inugram.helpers.tools.FocusModeHelper.isActive()
        if (!manual && !locked && !focus) return dialogs
        return dialogs.filterTo(ArrayList()) { dialog ->
            !(manual && isHidden(account, dialog.id)) && !(locked && ChatLockHelper.isHiddenInList(account, dialog.id)) &&
                !(focus && !desu.inugram.helpers.tools.FocusModeHelper.isAllowed(dialog.id))
        }
    }

    @JvmStatic
    fun shouldBlockCall(account: Int, userId: Long): Boolean =
        InuConfig.MANUAL_HIDE_BLOCK_CALLS.value && isHidden(account, userId)

    @JvmStatic
    fun shouldMaskPreview(account: Int, dialogId: Long): Boolean =
        InuConfig.MANUAL_HIDE.value && isHidden(account, dialogId)
}
