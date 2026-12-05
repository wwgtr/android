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

    private fun ids(): List<Long> = ManualHideHelper.hidden(currentAccount).sorted()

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
        items.add(UItem.asButton(ROW_CHANGE_CODE, R.drawable.msg_permissions, LocaleController.getString(R.string.InuSecretHideChangeCode)))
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
    }
}
