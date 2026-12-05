package desu.inugram.helpers.dialogs

import android.text.InputType
import android.widget.EditText
import desu.inugram.InuConfig
import desu.inugram.ui.showInputDialog
import desu.inugram.ui.tools.HiddenVaultActivity
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory
import java.security.MessageDigest

// entiny: chats hidden from the list that only come back when the secret code is typed into chat search
object SecretHideHelper {
    private fun hash(code: String): String =
        MessageDigest.getInstance("SHA-256").digest(("inu-hide:" + code).toByteArray()).joinToString("") { "%02x".format(it) }

    fun hasCode(): Boolean = InuConfig.SECRET_HIDE_CODE.value.isNotEmpty()

    fun matches(code: String): Boolean = hasCode() && hash(code.trim()) == InuConfig.SECRET_HIDE_CODE.value

    fun setCode(fragment: BaseFragment, done: () -> Unit) {
        showInputDialog(
            fragment, LocaleController.getString(R.string.InuSecretHideSetCode), LocaleController.getString(R.string.InuSecretHideCodeHint),
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD,
        ) { first ->
            if (first.trim().length < 4) return@showInputDialog false
            showInputDialog(
                fragment, LocaleController.getString(R.string.InuSecretHideRepeatCode), null,
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD,
            ) { second ->
                if (second.trim() != first.trim()) {
                    BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(R.string.InuSecretHideMismatch)).show()
                    return@showInputDialog true
                }
                InuConfig.SECRET_HIDE_CODE.value = hash(first.trim())
                done()
                true
            }
            true
        }
    }

    @JvmStatic
    fun hideSelected(fragment: BaseFragment, dialogs: List<Long>) {
        if (dialogs.isEmpty()) return
        val apply = {
            InuConfig.MANUAL_HIDE.value = true
            val account = fragment.getCurrentAccount()
            for (id in dialogs) ManualHideHelper.setHidden(account, id, true)
            BulletinFactory.of(fragment).createSimpleBulletin(
                R.raw.chats_infotip,
                LocaleController.formatString(R.string.InuSecretHideDone, dialogs.size),
                LocaleController.getString(R.string.InuSecretHideHow),
            ).show()
        }
        if (hasCode()) apply() else setCode(fragment) { apply() }
    }

    // entiny: the code never reaches the server search, the field is cleared before the vault opens
    @JvmStatic
    fun onSearchText(fragment: BaseFragment, field: EditText?, text: String): Boolean {
        if (text.length < 4 || !matches(text)) return false
        AndroidUtilities.runOnUIThread {
            field?.setText("")
            AndroidUtilities.hideKeyboard(field)
            fragment.getActionBar()?.closeSearchField()
            if (InuConfig.SECRET_HIDE_BIOMETRIC.value) openWithFingerprint(fragment) else fragment.presentFragment(HiddenVaultActivity())
        }
        return true
    }

    private fun openWithFingerprint(fragment: BaseFragment) {
        val activity = fragment.parentActivity
        if (activity !is androidx.fragment.app.FragmentActivity || !desu.inugram.helpers.security.BiometricHelper.canAuthenticate()) {
            fragment.presentFragment(HiddenVaultActivity())
            return
        }
        desu.inugram.helpers.security.BiometricHelper.gate(activity, true) { fragment.presentFragment(HiddenVaultActivity()) }
    }

    // entiny: the settings entry opens the vault with the fingerprint when there is one, otherwise it asks for the code
    fun openFromSettings(fragment: BaseFragment) {
        val activity = fragment.parentActivity ?: return
        if (!hasCode()) {
            setCode(fragment) { fragment.presentFragment(HiddenVaultActivity()) }
            return
        }
        if (activity is androidx.fragment.app.FragmentActivity && desu.inugram.helpers.security.BiometricHelper.canAuthenticate()) {
            desu.inugram.helpers.security.BiometricHelper.gate(activity, true) { fragment.presentFragment(HiddenVaultActivity()) }
            return
        }
        showInputDialog(
            fragment, LocaleController.getString(R.string.InuSecretHideVault), LocaleController.getString(R.string.InuSecretHideCodeHint),
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD,
        ) { code ->
            if (!matches(code)) return@showInputDialog false
            fragment.presentFragment(HiddenVaultActivity())
            true
        }
    }
}
