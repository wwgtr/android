package desu.inugram.helpers.chat

import androidx.core.content.edit
import desu.inugram.InuConfig
import desu.inugram.helpers.InuPrefs
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationsController

// entiny: extra actions hang off an existing regex filter by id, so the matching engine stays one engine
object RuleActionHelper {
    const val ARCHIVE = 1 shl 0
    const val MUTE = 1 shl 1
    const val MARK_READ = 1 shl 2

    private const val COOLDOWN_MS = 30_000L

    private val prefs by lazy {
        InuPrefs.of("inugram_rule_actions")
    }

    private val lastRun = HashMap<String, Long>()

    @JvmStatic
    fun isEnabled(): Boolean = InuConfig.RULE_ACTIONS.value

    fun actionsOf(filterId: String): Int = prefs.getInt(filterId, 0)

    fun setActions(filterId: String, mask: Int) {
        prefs.edit { if (mask == 0) remove(filterId) else putInt(filterId, mask) }
    }

    fun hasAny(filterId: String): Boolean = actionsOf(filterId) != 0

    fun label(mask: Int): String = buildString {
        if (mask and ARCHIVE != 0) append("A")
        if (mask and MUTE != 0) append("M")
        if (mask and MARK_READ != 0) append("R")
    }

    // entiny: one dialog cannot be re-archived every message, so each rule and chat pair has a cooldown
    @JvmStatic
    fun onMatched(account: Int, dialogId: Long, filterId: String) {
        if (!isEnabled()) return
        val mask = actionsOf(filterId)
        if (mask == 0) return
        val key = "$account:$dialogId:$filterId"
        val now = System.currentTimeMillis()
        synchronized(lastRun) {
            val previous = lastRun[key]
            if (previous != null && now - previous < COOLDOWN_MS) return
            lastRun[key] = now
        }
        AndroidUtilities.runOnUIThread {
            val controller = MessagesController.getInstance(account) ?: return@runOnUIThread
            runCatching {
                if (mask and ARCHIVE != 0) controller.addDialogToFolder(dialogId, 1, 0, 0L)
                if (mask and MUTE != 0) NotificationsController.getInstance(account)?.muteDialog(dialogId, 0L, true)
                if (mask and MARK_READ != 0) controller.markDialogAsReadNow(dialogId, 0L)
            }
        }
    }

    @JvmStatic
    fun forget(filterId: String) {
        setActions(filterId, 0)
    }
}
