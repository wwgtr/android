package desu.inugram.ui.tools

import android.os.Bundle
import android.view.View
import desu.inugram.helpers.notify.NotifyStyleHelper
import desu.inugram.ui.settings.SettingsPageActivity
import org.telegram.messenger.DialogObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserObject
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import org.telegram.ui.DialogsActivity

// entiny: chats with their own notification colour; tap changes it, long press removes it
class NotifyChatColorsActivity : SettingsPageActivity() {
    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuNotifyChatColors)

    private fun entries(): List<Pair<Long, Int>> = NotifyStyleHelper.chatColors().toList().sortedBy { it.first }

    private fun name(id: Long): String {
        val c = MessagesController.getInstance(currentAccount)
        return if (DialogObject.isUserDialog(id)) c.getUser(id)?.let { UserObject.getUserName(it) } ?: "ID $id" else c.getChat(-id)?.title ?: "ID $id"
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        entries().forEachIndexed { i, (id, color) ->
            val index = NotifyStyleHelper.PALETTE.indexOf(color).coerceAtLeast(0)
            items.add(UItem.asButton(ROW_BASE + i, "● " + name(id), LocaleController.getString(COLOR_NAMES[index])))
        }
        items.add(UItem.asButton(ROW_ADD, R.drawable.msg_add, LocaleController.getString(R.string.InuToolsAddChat)))
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuNotifyChatColorsInfo)))
    }

    private fun pickColor(onPicked: (Int) -> Unit) {
        AlertDialog.Builder(parentActivity ?: return, resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuNotifyColor))
            .setItems(COLOR_NAMES.map { LocaleController.getString(it) as CharSequence }.toTypedArray()) { _, which -> onPicked(NotifyStyleHelper.PALETTE[which]) }
            .show()
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (item.id == ROW_ADD) {
            val args = Bundle().apply {
                putBoolean("onlySelect", true)
                putInt("dialogsType", DialogsActivity.DIALOGS_TYPE_FORWARD)
                putBoolean("canSelectTopics", false)
            }
            val picker = DialogsActivity(args)
            picker.setDelegate { activity, dids, _, _, _, _, _, _ ->
                val id = dids.firstOrNull()?.dialogId
                activity.finishFragment()
                if (id != null) pickColor { color -> NotifyStyleHelper.setChatColor(id, color); listView?.adapter?.update(true) }
                true
            }
            presentFragment(picker)
            return
        }
        val entry = entries().getOrNull(item.id - ROW_BASE) ?: return
        pickColor { color -> NotifyStyleHelper.setChatColor(entry.first, color); listView?.adapter?.update(true) }
    }

    override fun onLongClick(item: UItem, view: View, position: Int, x: Float, y: Float): Boolean {
        val entry = entries().getOrNull(item.id - ROW_BASE) ?: return false
        NotifyStyleHelper.setChatColor(entry.first, null)
        listView?.adapter?.update(true)
        return true
    }

    companion object {
        private const val ROW_BASE = 48000
        private const val ROW_ADD = 47999
        val COLOR_NAMES = intArrayOf(R.string.InuColorBlue, R.string.InuColorGreen, R.string.InuColorYellow, R.string.InuColorRed, R.string.InuColorPurple, R.string.InuColorPink, R.string.InuColorTeal, R.string.InuColorGray)
    }
}
