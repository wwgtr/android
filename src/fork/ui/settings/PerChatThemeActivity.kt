package desu.inugram.ui.settings

import desu.inugram.SearchRegistry
import desu.inugram.helpers.theme.ChatThemeOverrideHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.tgnet.ResultCallback
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.EmojiThemes
import org.telegram.messenger.ChatThemeController

class PerChatThemeActivity : ChatSelectionActivity() {
    override fun titleRes(): Int = R.string.InuPerChatTheme

    override fun infoRes(): Int = R.string.InuPerChatThemeInfo

    override fun emptyRes(): Int = R.string.InuPerChatThemeEmpty

    override fun addRes(): Int = R.string.InuPerChatThemeAdd

    override fun selected(): List<Long> = ChatThemeOverrideHelper.all().keys.sorted()

    override fun setSelected(dialogId: Long, value: Boolean) {
        if (!value) {
            ChatThemeOverrideHelper.set(dialogId, null)
            return
        }
        ChatThemeController.getInstance(currentAccount).requestAllChatThemes(object : ResultCallback<List<EmojiThemes>> {
            override fun onComplete(result: List<EmojiThemes>?) {
                AndroidUtilities.runOnUIThread { pickTheme(dialogId, result.orEmpty()) }
            }
        }, false)
    }

    private fun pickTheme(dialogId: Long, themes: List<EmojiThemes>) {
        val context = context ?: return
        val usable = themes.filter { !it.getEmoticon().isNullOrEmpty() && it.getThemeKey()?.toSavedString() != null }
        if (usable.isEmpty()) return
        AlertDialog.Builder(context, resourceProvider)
            .setTitle(dialogTitle(dialogId))
            .setItems(usable.map { it.getEmoticon() as CharSequence }.toTypedArray()) { _, which ->
                ChatThemeOverrideHelper.set(dialogId, usable[which].getThemeKey().toSavedString())
                listView?.adapter?.update(true)
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }

    companion object {
        @JvmField
        val PAGE = SearchRegistry.Page(
            slug = "per-chat-theme-chats",
            titleRes = R.string.InuPerChatTheme,
            iconRes = R.drawable.msg_theme,
            factory = ::PerChatThemeActivity,
            entries = emptyList(),
        )
    }
}
