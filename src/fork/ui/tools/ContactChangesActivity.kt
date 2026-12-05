package desu.inugram.ui.tools

import android.view.View
import desu.inugram.helpers.tools.ContactChangesHelper
import desu.inugram.ui.settings.SettingsPageActivity
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserObject
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class ContactChangesActivity : SettingsPageActivity() {
    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuContactChanges)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        val log = ContactChangesHelper.log()
        if (log.isEmpty()) {
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuContactChangesEmpty)))
            return
        }
        val controller = MessagesController.getInstance(currentAccount)
        var id = ROW_BASE
        for (change in log) {
            val name = controller.getUser(change.userId)?.let { UserObject.getUserName(it) } ?: "ID ${change.userId}"
            items.add(UItem.asHeader("$name · ${LocaleController.formatDateTime(change.date / 1000L, true)}"))
            items.add(UItem.asShadow(change.text))
            id++
        }
        items.add(UItem.asButton(ROW_CLEAR, R.drawable.msg_delete, LocaleController.getString(R.string.InuContactChangesClear)).red())
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (item.id == ROW_CLEAR) {
            ContactChangesHelper.clear()
            listView?.adapter?.update(true)
        }
    }

    companion object {
        private const val ROW_BASE = 34000
        private const val ROW_CLEAR = 33999
    }
}
