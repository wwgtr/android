package desu.inugram.ui.settings

import android.view.View
import desu.inugram.helpers.DialogPicker
import desu.inugram.helpers.InuUtils
import org.telegram.messenger.DialogObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserObject
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

// entiny: one picker page for every feature that keeps a chosen set of chats
abstract class ChatSelectionActivity : SettingsPageActivity() {

    protected abstract fun titleRes(): Int

    protected abstract fun infoRes(): Int

    protected abstract fun emptyRes(): Int

    protected abstract fun addRes(): Int

    protected abstract fun selected(): List<Long>

    protected abstract fun setSelected(dialogId: Long, value: Boolean)

    protected open fun accepts(dialogId: Long): Boolean = true

    protected open fun pickFromAllChats(): Boolean = false

    override fun getTitle(): CharSequence = LocaleController.getString(titleRes())

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        val list = selected()
        if (list.isEmpty()) {
            items.add(UItem.asShadow(LocaleController.getString(emptyRes())))
        } else {
            items.add(UItem.asHeader(LocaleController.getString(titleRes())))
            list.forEachIndexed { index, dialogId ->
                items.add(UItem.asButton(ROW_BASE + index, dialogTitle(dialogId), LocaleController.getString(R.string.Remove)))
            }
            items.add(UItem.asShadow(LocaleController.getString(infoRes())))
        }
        items.add(UItem.asButton(BUTTON_ADD, LocaleController.getString(addRes())))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when {
            item.id == BUTTON_ADD -> DialogPicker.pick(this, pickFromAllChats()) { dialogId ->
                if (accepts(dialogId)) {
                    setSelected(dialogId, true)
                    listView?.adapter?.update(true)
                }
            }

            item.id >= ROW_BASE -> {
                val dialogId = selected().getOrNull(item.id - ROW_BASE) ?: return
                confirmRemove(dialogId)
            }
        }
    }

    private fun confirmRemove(dialogId: Long) {
        val context = context ?: return
        AlertDialog.Builder(context, resourceProvider)
            .setTitle(dialogTitle(dialogId))
            .setPositiveButton(LocaleController.getString(R.string.Remove)) { _, _ ->
                setSelected(dialogId, false)
                listView?.adapter?.update(true)
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }

    protected fun dialogTitle(dialogId: Long): String {
        val controller = MessagesController.getInstance(currentAccount)
        if (DialogObject.isUserDialog(dialogId)) {
            val user = controller.getUser(dialogId)
            if (user != null) return UserObject.getUserName(user)
        } else {
            val chat = controller.getChat(-dialogId)
            if (chat != null) return chat.title
        }
        return "ID $dialogId"
    }

    companion object {
        private val BUTTON_ADD = InuUtils.generateId()
        private const val ROW_BASE = 27000
    }
}
