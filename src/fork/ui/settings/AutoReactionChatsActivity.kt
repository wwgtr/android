package desu.inugram.ui.settings

import desu.inugram.InuConfig
import desu.inugram.SearchRegistry
import desu.inugram.helpers.chat.AutoReactionHelper
import org.telegram.messenger.R

class AutoReactionChatsActivity : ChatSelectionActivity() {
    override fun titleRes(): Int = R.string.InuAutoReaction

    override fun infoRes(): Int = R.string.InuAutoReactionInfo

    override fun emptyRes(): Int = R.string.InuAutoReactionEmpty

    override fun addRes(): Int = R.string.InuAutoReactionAdd

    override fun selected(): List<Long> =
        InuConfig.AUTO_REACTION_CHATS.value.mapNotNull { it.toLongOrNull() }.sorted()

    override fun pickFromAllChats(): Boolean = true

    override fun setSelected(dialogId: Long, value: Boolean) {
        if (AutoReactionHelper.isTarget(dialogId) != value) AutoReactionHelper.toggleTarget(dialogId)
        if (!value) {
            AutoReactionHelper.setChatEmoji(dialogId, null)
            return
        }
        AutoReactionHelper.pickEmoji(this, true) { emoji ->
            AutoReactionHelper.setChatEmoji(dialogId, emoji)
            listView?.adapter?.update(true)
        }
    }

    companion object {
        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "auto-reaction-chats",
            titleRes = R.string.InuAutoReaction,
            iconRes = R.drawable.msg_emoji_smiles,
            factory = ::AutoReactionChatsActivity,
            entries = emptyList(),
        )
    }
}
