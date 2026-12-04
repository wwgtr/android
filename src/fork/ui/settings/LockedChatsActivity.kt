package desu.inugram.ui.settings

import desu.inugram.SearchRegistry
import desu.inugram.helpers.security.ChatLockHelper
import org.telegram.messenger.R

class LockedChatsActivity : ChatSelectionActivity() {
    override fun titleRes(): Int = R.string.InuChatLock

    override fun infoRes(): Int = R.string.InuChatLockInfo

    override fun emptyRes(): Int = R.string.InuChatLockEmpty

    override fun addRes(): Int = R.string.InuChatLockAdd

    override fun selected(): List<Long> = ChatLockHelper.locked(currentAccount).sorted()

    override fun setSelected(dialogId: Long, value: Boolean) =
        ChatLockHelper.setLocked(currentAccount, dialogId, value)

    companion object {
        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "chat-lock-list",
            titleRes = R.string.InuChatLock,
            iconRes = R.drawable.msg_secret,
            factory = ::LockedChatsActivity,
            entries = emptyList(),
        )
    }
}
