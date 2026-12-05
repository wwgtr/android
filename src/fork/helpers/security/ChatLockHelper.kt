package desu.inugram.helpers.security

import android.content.Context
import androidx.core.content.edit
import desu.inugram.InuConfig
import desu.inugram.helpers.InuPrefs
import org.telegram.messenger.DialogObject
import org.telegram.messenger.UserConfig

object ChatLockHelper {
    private const val SERVICE_DIALOG = 777000L

    private val prefs by lazy {
        InuPrefs.of("inugram_chat_lock")
    }

    @Volatile
    private var lockedCache: Map<Int, Set<Long>>? = null

    private val unlocked = Array(UserConfig.MAX_ACCOUNT_COUNT) { HashSet<Long>() }

    @JvmStatic
    fun isLocked(account: Int, dialogId: Long): Boolean {
        if (!InuConfig.CHAT_LOCK.value) return false
        if (dialogId == SERVICE_DIALOG || DialogObject.isFolderDialogId(dialogId)) return false
        return locked(account).contains(dialogId)
    }

    @JvmStatic
    fun isHiddenInList(account: Int, dialogId: Long): Boolean =
        InuConfig.CHAT_LOCK_HIDE.value && isLocked(account, dialogId) && !isUnlocked(account, dialogId)

    @JvmStatic
    fun isUnlocked(account: Int, dialogId: Long): Boolean =
        synchronized(unlocked) { unlocked[account].contains(dialogId) }

    @JvmStatic
    fun needsAuth(account: Int, dialogId: Long): Boolean =
        isLocked(account, dialogId) && !isUnlocked(account, dialogId)

    // entiny: the grant is per process, so a locked chat asks again after the app is killed
    @JvmStatic
    fun grant(account: Int, dialogId: Long) {
        synchronized(unlocked) { unlocked[account].add(dialogId) }
    }

    @JvmStatic
    fun revoke(account: Int, dialogId: Long) {
        synchronized(unlocked) { unlocked[account].remove(dialogId) }
    }

    @JvmStatic
    fun revokeAll() {
        synchronized(unlocked) { for (set in unlocked) set.clear() }
    }

    @JvmStatic
    fun open(context: Context?, account: Int, dialogId: Long, onUnlocked: Runnable) {
        if (!needsAuth(account, dialogId)) {
            onUnlocked.run()
            return
        }
        BiometricHelper.gate(context, true, {
            grant(account, dialogId)
            onUnlocked.run()
        }, null)
    }

    // entiny: a locked chat opened from anywhere asks first; a long-press peek is refused instead of prompting
    @JvmStatic
    fun interceptPresent(layout: org.telegram.ui.ActionBar.INavigationLayout, params: org.telegram.ui.ActionBar.INavigationLayout.NavigationParams): Boolean {
        if (!InuConfig.CHAT_LOCK.value) return false
        val fragment = params.fragment as? org.telegram.ui.ChatActivity ?: return false
        val args = fragment.arguments ?: return false
        val dialogId = when {
            args.getLong("user_id", 0L) != 0L -> args.getLong("user_id")
            args.getLong("chat_id", 0L) != 0L -> -args.getLong("chat_id")
            else -> return false
        }
        val account = fragment.currentAccount
        if (!needsAuth(account, dialogId)) return false
        if (params.preview) return true
        open(layout.parentActivity, account, dialogId) { layout.presentFragment(params) }
        return true
    }

    fun locked(account: Int): Set<Long> {
        val cache = lockedCache ?: loadAll().also { lockedCache = it }
        return cache[account] ?: emptySet()
    }

    private fun loadAll(): Map<Int, Set<Long>> {
        val map = HashMap<Int, Set<Long>>()
        for (a in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            val stored = prefs.getStringSet("lockedChats$a", null) ?: continue
            map[a] = stored.mapNotNull { it.toLongOrNull() }.toHashSet()
        }
        return map
    }

    fun setLocked(account: Int, dialogId: Long, value: Boolean) {
        val next = locked(account).toHashSet()
        if (value) next.add(dialogId) else next.remove(dialogId)
        prefs.edit { putStringSet("lockedChats$account", next.map(Long::toString).toHashSet()) }
        lockedCache = null
        if (!value) revoke(account, dialogId)
    }

    @JvmStatic
    fun toggle(account: Int, dialogId: Long): Boolean {
        val next = !isLocked(account, dialogId)
        setLocked(account, dialogId, next)
        return next
    }

    @JvmStatic
    fun count(account: Int): Int = locked(account).size

    @JvmStatic
    fun isAvailable(): Boolean = BiometricHelper.isSupported()

    // entiny: a locked chat must not leak its text into the list preview or a notification
    @JvmStatic
    fun shouldMaskPreview(account: Int, dialogId: Long): Boolean =
        InuConfig.CHAT_LOCK_MASK_PREVIEW.value && needsAuth(account, dialogId)
}
