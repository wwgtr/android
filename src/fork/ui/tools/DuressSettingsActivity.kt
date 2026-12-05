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
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.UItem
import org.telegram.ui.PasscodeActivity
import org.telegram.ui.Components.UniversalAdapter

// entiny: a guided page: what the duress code is, the three steps it needs with their state, and where and when to type it
class DuressSettingsActivity : SettingsPageActivity() {
    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuDuress)

    private fun mark(done: Boolean): String = LocaleController.getString(if (done) R.string.InuDuressStepDone else R.string.InuDuressStepTodo)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        val hasPasscode = SharedConfig.passcodeHash.isNotEmpty()
        val hasCode = DuressHelper.hasCode()
        val targets = DuressHelper.getTargets(currentAccount).size
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuDuressWhat)))
        items.add(UItem.asHeader(LocaleController.getString(if (DuressHelper.isArmed() && hasPasscode) R.string.InuDuressReady else R.string.InuDuressNotReady)))
        items.add(UItem.asButton(ROW_PASSCODE, R.drawable.msg_secret, LocaleController.getString(R.string.InuDuressStep1), mark(hasPasscode)))
        items.add(UItem.asButton(ROW_CODE, R.drawable.msg_permissions, LocaleController.getString(R.string.InuDuressStep2), mark(hasCode)))
        items.add(UItem.asButton(ROW_CHATS, R.drawable.msg_delete, LocaleController.getString(R.string.InuDuressStep3), if (targets > 0) targets.toString() else mark(false)))
        if (hasCode) items.add(UItem.asButton(ROW_REMOVE, R.drawable.msg_clear, LocaleController.getString(R.string.InuDuressRemove)).red())
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuDuressWhereWhen)))
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuDuressWipe)))
        items.add(UItem.asCheck(ROW_REVOKE, LocaleController.getString(R.string.InuDuressRevoke)).setChecked(DuressHelper.revoke))
        items.add(UItem.asCheck(ROW_ARCHIVE, LocaleController.getString(R.string.InuDuressArchive)).setChecked(DuressHelper.wipeArchive))
        items.add(UItem.asCheck(ROW_DRAFTS, LocaleController.getString(R.string.InuDuressDrafts)).setChecked(DuressHelper.wipeDrafts))
        items.add(UItem.asCheck(ROW_TOP, LocaleController.getString(R.string.InuDuressTopPeers)).setChecked(DuressHelper.wipeTopPeers))
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuDuressAfter)))
    }

    private fun askCode() {
        if (SharedConfig.passcodeHash.isEmpty()) {
            BulletinFactory.of(this).createErrorBulletin(LocaleController.getString(R.string.InuDuressNeedPasscode)).show()
            return
        }
        val pin = SharedConfig.passcodeType == SharedConfig.PASSCODE_TYPE_PIN
        showInputDialog(
            this, LocaleController.getString(R.string.InuDuressCode),
            LocaleController.getString(if (pin) R.string.InuDuressCodeHintPin else R.string.InuDuressCodeHintPassword),
            inputType = if (pin) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
        ) { text ->
            val code = text.trim()
            // entiny: the lock screen only takes four digits when the telegram passcode is a pin, so a longer duress code could never be typed
            if (pin && (code.length != 4 || !code.all { it.isDigit() })) return@showInputDialog false
            if (!pin && code.length < 4) return@showInputDialog false
            if (SharedConfig.checkPasscode(code)) {
                BulletinFactory.of(this).createErrorBulletin(LocaleController.getString(R.string.InuDuressSameAsReal)).show()
                return@showInputDialog false
            }
            if (desu.inugram.helpers.security.CodeClash.reject(this, code, desu.inugram.helpers.security.CodeClash.Kind.DURESS)) return@showInputDialog false
            DuressHelper.setCode(code)
            listView?.adapter?.update(true)
            true
        }
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            ROW_PASSCODE -> presentFragment(PasscodeActivity.determineOpenFragment())
            ROW_CODE -> askCode()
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
        private const val ROW_PASSCODE = 38008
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
