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
            if (desu.inugram.helpers.security.CodeClash.reject(fragment, first, desu.inugram.helpers.security.CodeClash.Kind.HIDDEN)) return@showInputDialog false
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

    private fun hasDecoy(): Boolean = InuConfig.SECRET_HIDE_DECOY_CODE.value.isNotEmpty()

    private fun matchesDecoy(code: String): Boolean = hasDecoy() && hash("decoy:" + code.trim()) == InuConfig.SECRET_HIDE_DECOY_CODE.value

    fun matchesDecoyCode(code: String): Boolean = matchesDecoy(code)

    // entiny: a second code that opens an empty vault, for when someone makes you open the hidden chats
    fun setDecoyCode(fragment: BaseFragment, done: () -> Unit) {
        showInputDialog(
            fragment, LocaleController.getString(R.string.InuSecretHideDecoy), LocaleController.getString(R.string.InuSecretHideCodeHint),
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD,
        ) { code ->
            val c = code.trim()
            if (c.isEmpty()) {
                InuConfig.SECRET_HIDE_DECOY_CODE.value = ""
                done()
                return@showInputDialog true
            }
            if (c.length < 4) return@showInputDialog false
            if (desu.inugram.helpers.security.CodeClash.reject(fragment, c, desu.inugram.helpers.security.CodeClash.Kind.DECOY)) return@showInputDialog false
            if (matches(c)) {
                BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(R.string.InuSecretHideDecoySame)).show()
                return@showInputDialog false
            }
            InuConfig.SECRET_HIDE_DECOY_CODE.value = hash("decoy:$c")
            done()
            true
        }
    }

    private fun openVault(fragment: BaseFragment, decoy: Boolean) {
        fragment.presentFragment(HiddenVaultActivity.create(decoy))
    }

    private fun askCode(fragment: BaseFragment) {
        showInputDialog(
            fragment, LocaleController.getString(R.string.InuSecretHideVault), LocaleController.getString(R.string.InuSecretHideCodeHint),
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD,
        ) { code ->
            when {
                matches(code) -> openVault(fragment, false)
                matchesDecoy(code) -> openVault(fragment, true)
                else -> return@showInputDialog false
            }
            true
        }
    }

    // entiny: long press on the new chat button; the fingerprint opens the vault, cancelling it falls back to the code
    @JvmStatic
    fun onFabLongPress(fragment: BaseFragment): Boolean {
        if (!InuConfig.SECRET_HIDE_FAB.value || !hasCode()) return false
        val activity = fragment.parentActivity ?: return false
        if (activity is androidx.fragment.app.FragmentActivity && desu.inugram.helpers.security.BiometricHelper.canAuthenticate()) {
            desu.inugram.helpers.security.BiometricHelper.gate(activity, true, { openVault(fragment, false) }, { askCode(fragment) })
        } else {
            askCode(fragment)
        }
        return true
    }

    // entiny: hidden chats are taken out of the local search results so a name search cannot reveal them
    @JvmStatic
    fun filterSearch(account: Int, result: java.util.ArrayList<Any>?, names: java.util.ArrayList<CharSequence>?, dialogsType: Int) {
        if (result == null || !InuConfig.SECRET_HIDE_STRICT.value) return
        // entiny: the forward picker may still find hidden chats by name when the user allows it
        if (dialogsType == org.telegram.ui.DialogsActivity.DIALOGS_TYPE_FORWARD && InuConfig.SECRET_HIDE_ALLOW_FORWARD.value) return
        val hidden = ManualHideHelper.hidden(account)
        if (hidden.isEmpty()) return
        for (i in result.indices.reversed()) {
            val id = when (val o = result[i]) {
                is org.telegram.tgnet.TLRPC.User -> o.id
                is org.telegram.tgnet.TLRPC.Chat -> -o.id
                is org.telegram.tgnet.TLRPC.EncryptedChat -> org.telegram.messenger.DialogObject.makeEncryptedDialogId(o.id.toLong())
                else -> continue
            }
            if (hidden.contains(id)) {
                result.removeAt(i)
                if (names != null && i < names.size) names.removeAt(i)
            }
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
        if (text.length >= 4 && matchesDecoy(text)) {
            AndroidUtilities.runOnUIThread {
                field?.setText("")
                AndroidUtilities.hideKeyboard(field)
                fragment.getActionBar()?.closeSearchField()
                openVault(fragment, true)
            }
            return true
        }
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
