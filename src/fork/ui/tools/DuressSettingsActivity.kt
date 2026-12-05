package desu.inugram.ui.tools

import android.text.InputType
import android.view.View
import desu.inugram.helpers.security.DuressHelper
import desu.inugram.ui.settings.ChatSelectionActivity
import desu.inugram.ui.settings.SettingsPageActivity
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.SharedConfig
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

// entiny: settings for the duress passcode, which only works while a telegram passcode is set
class DuressSettingsActivity : SettingsPageActivity() {
    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuDuress)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        if (SharedConfig.passcodeHash.isEmpty()) items.add(UItem.asShadow(LocaleController.getString(R.string.InuDuressNeedPasscode)))
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuDuress)))
        items.add(UItem.asButton(ROW_CODE, R.drawable.msg_permissions, LocaleController.getString(R.string.InuDuressCode),
            LocaleController.getString(if (DuressHelper.hasCode()) R.string.InuCalculatorCodeSet else R.string.InuToolsNotSet)))
        items.add(UItem.asButton(ROW_CHATS, R.drawable.msg_delete, LocaleController.getString(R.string.InuDuressChats),
            DuressHelper.getTargets(currentAccount).size.toString()))
        if (DuressHelper.hasCode()) items.add(UItem.asButton(ROW_REMOVE, R.drawable.msg_clear, LocaleController.getString(R.string.InuDuressRemove)).red())
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuDuressInfo)))
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuDuressWipe)))
        items.add(UItem.asCheck(ROW_REVOKE, LocaleController.getString(R.string.InuDuressRevoke)).setChecked(DuressHelper.revoke))
        items.add(UItem.asCheck(ROW_ARCHIVE, LocaleController.getString(R.string.InuDuressArchive)).setChecked(DuressHelper.wipeArchive))
        items.add(UItem.asCheck(ROW_DRAFTS, LocaleController.getString(R.string.InuDuressDrafts)).setChecked(DuressHelper.wipeDrafts))
        items.add(UItem.asCheck(ROW_TOP, LocaleController.getString(R.string.InuDuressTopPeers)).setChecked(DuressHelper.wipeTopPeers))
        items.add(UItem.asShadow(null))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            ROW_CODE -> showInputDialog(this, LocaleController.getString(R.string.InuDuressCode), LocaleController.getString(R.string.InuDuressCodeHint),
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD) { text ->
                if (text.trim().length < 4) return@showInputDialog false
                DuressHelper.setCode(text.trim())
                listView?.adapter?.update(true)
                true
            }
            ROW_CHATS -> presentFragment(DuressChatsActivity())
            ROW_REMOVE -> { DuressHelper.removeCode(); listView?.adapter?.update(true) }
            ROW_REVOKE -> { DuressHelper.revoke = !DuressHelper.revoke; listView?.adapter?.update(true) }
            ROW_ARCHIVE -> { DuressHelper.wipeArchive = !DuressHelper.wipeArchive; listView?.adapter?.update(true) }
            ROW_DRAFTS -> { DuressHelper.wipeDrafts = !DuressHelper.wipeDrafts; listView?.adapter?.update(true) }
            ROW_TOP -> { DuressHelper.wipeTopPeers = !DuressHelper.wipeTopPeers; listView?.adapter?.update(true) }
        }
    }

    override fun onResume() {
        super.onResume()
        listView?.adapter?.update(true)
    }

    companion object {
        private const val ROW_CODE = 38001
        private const val ROW_CHATS = 38002
        private const val ROW_REMOVE = 38003
        private const val ROW_REVOKE = 38004
        private const val ROW_ARCHIVE = 38005
        private const val ROW_DRAFTS = 38006
        private const val ROW_TOP = 38007
    }
}

class DuressChatsActivity : ChatSelectionActivity() {
    override fun titleRes(): Int = R.string.InuDuressChats
    override fun infoRes(): Int = R.string.InuDuressInfo
    override fun emptyRes(): Int = R.string.InuToolsNoChats
    override fun addRes(): Int = R.string.InuToolsAddChat
    override fun pickFromAllChats(): Boolean = true
    override fun selected(): List<Long> = DuressHelper.getTargets(currentAccount).sorted()
    override fun setSelected(dialogId: Long, value: Boolean) {
        val next = DuressHelper.getTargets(currentAccount).toHashSet()
        if (value) next.add(dialogId) else next.remove(dialogId)
        DuressHelper.setTargets(currentAccount, next)
    }
}
