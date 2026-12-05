package desu.inugram.ui.tools

import android.os.Bundle
import android.view.View
import desu.inugram.helpers.dialogs.ManualHideHelper
import desu.inugram.helpers.dialogs.SecretHideHelper
import desu.inugram.ui.settings.SettingsPageActivity
import org.telegram.messenger.DialogObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserObject
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ChatActivity
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

// entiny: the list behind the secret code; tap opens the chat, long press brings it back to the main list
class HiddenVaultActivity : SettingsPageActivity() {
    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuSecretHideVault)

    private var decoy = false

    private fun ids(): List<Long> = if (decoy) emptyList() else ManualHideHelper.hidden(currentAccount).sorted()

    private fun title(id: Long): String {
        val c = MessagesController.getInstance(currentAccount)
        return if (DialogObject.isUserDialog(id)) c.getUser(id)?.let { UserObject.getUserName(it) } ?: "ID $id"
        else c.getChat(-id)?.title ?: "ID $id"
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        val list = ids()
        if (list.isEmpty()) {
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuSecretHideEmpty)))
        } else {
            items.add(UItem.asHeader(LocaleController.getString(R.string.InuSecretHideVault)))
            list.forEachIndexed { i, id -> items.add(UItem.asButton(ROW_BASE + i, if (id > 0) R.drawable.msg_contacts else R.drawable.msg_groups, title(id))) }
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuSecretHideVaultInfo)))
        }
        if (decoy) return
        items.add(UItem.asButton(ROW_CHANGE_CODE, R.drawable.msg_permissions, LocaleController.getString(R.string.InuSecretHideChangeCode)))
        items.add(UItem.asButton(ROW_DECOY, R.drawable.msg_secret, LocaleController.getString(R.string.InuSecretHideDecoy), LocaleController.getString(if (desu.inugram.InuConfig.SECRET_HIDE_DECOY_CODE.value.isNotEmpty()) R.string.InuDuressStepDone else R.string.InuDuressStepTodo)))
        items.add(UItem.asCheck(ROW_FAB, LocaleController.getString(R.string.InuSecretHideFab)).setChecked(desu.inugram.InuConfig.SECRET_HIDE_FAB.value))
        items.add(UItem.asCheck(ROW_STRICT, LocaleController.getString(R.string.InuSecretHideStrict)).setChecked(desu.inugram.InuConfig.SECRET_HIDE_STRICT.value))
        if (desu.inugram.InuConfig.SECRET_HIDE_STRICT.value) {
            items.add(UItem.asCheck(ROW_FORWARD, LocaleController.getString(R.string.InuSecretHideAllowForward)).setChecked(desu.inugram.InuConfig.SECRET_HIDE_ALLOW_FORWARD.value))
        }
        if (desu.inugram.helpers.security.BiometricHelper.isSupported()) {
            items.add(UItem.asCheck(ROW_BIOMETRIC, LocaleController.getString(R.string.InuSecretHideBiometric)).setChecked(desu.inugram.InuConfig.SECRET_HIDE_BIOMETRIC.value))
        }
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuSecretHideBiometricInfo)))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (item.id == ROW_CHANGE_CODE) {
            SecretHideHelper.setCode(this) {}
            return
        }
        if (item.id == ROW_DECOY) {
            SecretHideHelper.setDecoyCode(this) { listView?.adapter?.update(true) }
            return
        }
        if (item.id == ROW_FAB) {
            desu.inugram.InuConfig.SECRET_HIDE_FAB.value = !desu.inugram.InuConfig.SECRET_HIDE_FAB.value
            listView?.adapter?.update(true)
            return
        }
        if (item.id == ROW_STRICT) {
            desu.inugram.InuConfig.SECRET_HIDE_STRICT.value = !desu.inugram.InuConfig.SECRET_HIDE_STRICT.value
            listView?.adapter?.update(true)
            return
        }
        if (item.id == ROW_FORWARD) {
            desu.inugram.InuConfig.SECRET_HIDE_ALLOW_FORWARD.value = !desu.inugram.InuConfig.SECRET_HIDE_ALLOW_FORWARD.value
            listView?.adapter?.update(true)
            return
        }
        if (item.id == ROW_BIOMETRIC) {
            desu.inugram.InuConfig.SECRET_HIDE_BIOMETRIC.value = !desu.inugram.InuConfig.SECRET_HIDE_BIOMETRIC.value
            listView?.adapter?.update(true)
            return
        }
        val id = ids().getOrNull(item.id - ROW_BASE) ?: return
        val args = Bundle()
        if (id > 0) args.putLong("user_id", id) else args.putLong("chat_id", -id)
        presentFragment(ChatActivity(args))
    }

    override fun onLongClick(item: UItem, view: View, position: Int, x: Float, y: Float): Boolean {
        val id = ids().getOrNull(item.id - ROW_BASE) ?: return false
        val ctx = parentActivity ?: return false
        AlertDialog.Builder(ctx, resourceProvider)
            .setTitle(title(id))
            .setMessage(LocaleController.getString(R.string.InuSecretHideUnhideAsk))
            .setPositiveButton(LocaleController.getString(R.string.InuSecretHideUnhide)) { _, _ ->
                ManualHideHelper.setHidden(currentAccount, id, false)
                listView?.adapter?.update(true)
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
        return true
    }

    companion object {
        private const val ROW_BASE = 35000
        private const val ROW_CHANGE_CODE = 34999
        private const val ROW_BIOMETRIC = 34998
        private const val ROW_DECOY = 34997
        private const val ROW_FAB = 34996
        private const val ROW_STRICT = 34995
        private const val ROW_FORWARD = 34994

        fun create(decoy: Boolean): HiddenVaultActivity = HiddenVaultActivity().also { it.decoy = decoy }
    }
}
