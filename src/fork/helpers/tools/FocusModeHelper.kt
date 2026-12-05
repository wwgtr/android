package desu.inugram.helpers.tools

import desu.inugram.InuConfig
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.UserConfig

// entiny: while focus runs only the chosen chats stay in the list; it ends by itself at the set time
object FocusModeHelper {
    @JvmStatic
    fun isActive(): Boolean =
        InuConfig.FOCUS_MODE.value && System.currentTimeMillis() < InuConfig.FOCUS_UNTIL.value

    @JvmStatic
    fun isAllowed(dialogId: Long): Boolean = InuConfig.FOCUS_CHATS.value.contains(dialogId.toString())

    fun start() {
        InuConfig.FOCUS_UNTIL.value = System.currentTimeMillis() + InuConfig.FOCUS_HOURS.value.coerceIn(1, 12) * 3_600_000L
        refreshLists()
    }

    fun stop() {
        InuConfig.FOCUS_UNTIL.value = 0L
        refreshLists()
    }

    fun remainingMinutes(): Long = ((InuConfig.FOCUS_UNTIL.value - System.currentTimeMillis()) / 60_000L).coerceAtLeast(0L)

    fun checkExpiry() {
        val until = InuConfig.FOCUS_UNTIL.value
        if (until != 0L && System.currentTimeMillis() >= until) stop()
    }

    private fun refreshLists() {
        for (a in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            if (!UserConfig.getInstance(a).isClientActivated) continue
            MessagesController.getInstance(a).sortDialogs(null)
            NotificationCenter.getInstance(a).postNotificationName(NotificationCenter.dialogsNeedReload)
        }
    }
}
