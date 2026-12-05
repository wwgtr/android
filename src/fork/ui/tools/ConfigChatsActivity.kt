package desu.inugram.ui.tools

import desu.inugram.InuConfig
import desu.inugram.ui.settings.ChatSelectionActivity

// entiny: the chat picker page for any tools feature that keeps a set of dialog ids
class ConfigChatsActivity(
    private val item: InuConfig.StringSetItem,
    private val title: Int,
    private val info: Int,
    private val empty: Int,
    private val add: Int,
    private val filter: (Long) -> Boolean = { true },
    private val allChats: Boolean = true,
) : ChatSelectionActivity() {
    override fun pickFromAllChats(): Boolean = allChats

    override fun titleRes(): Int = title

    override fun infoRes(): Int = info

    override fun emptyRes(): Int = empty

    override fun addRes(): Int = add

    override fun accepts(dialogId: Long): Boolean = filter(dialogId)

    override fun selected(): List<Long> = item.value.mapNotNull { it.toLongOrNull() }.sorted()

    override fun setSelected(dialogId: Long, value: Boolean) {
        val set = HashSet(item.value)
        if (value) set.add(dialogId.toString()) else set.remove(dialogId.toString())
        item.value = set
    }
}
