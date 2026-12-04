package desu.inugram.ui.settings

import desu.inugram.SearchRegistry
import desu.inugram.helpers.dialogs.ManualHideHelper
import org.telegram.messenger.R

class HiddenChatsActivity : ChatSelectionActivity() {
    override fun titleRes(): Int = R.string.InuManualHide

    override fun infoRes(): Int = R.string.InuManualHideInfo

    override fun emptyRes(): Int = R.string.InuManualHideEmpty

    override fun addRes(): Int = R.string.InuManualHideAdd

    override fun selected(): List<Long> = ManualHideHelper.hidden(currentAccount).sorted()

    override fun setSelected(dialogId: Long, value: Boolean) =
        ManualHideHelper.setHidden(currentAccount, dialogId, value)

    companion object {
        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "hidden-chats-list",
            titleRes = R.string.InuManualHide,
            iconRes = R.drawable.msg_archive_hide,
            factory = ::HiddenChatsActivity,
            entries = emptyList(),
        )
    }
}
