package desu.inugram.helpers.security

import desu.inugram.helpers.InuPrefs
import desu.inugram.helpers.archive.ArchiveErase
import android.content.Intent
import android.text.InputType
import android.widget.EditText
import android.util.Base64
import androidx.core.content.edit
import desu.inugram.ui.settings.PasscodeSettingsActivity
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ContactsController
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationsController
import org.telegram.messenger.R
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.UserConfig
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.LaunchActivity
import org.telegram.ui.PasscodeActivity

object PasscodeHelper {
    const val PANIC_ACCOUNT = Int.MAX_VALUE

    private val prefs by lazy {
        InuPrefs.of("inugram_passcode")
    }

    // entiny: the real passcode is checked before the duress and panic codes, so a duress or panic code that equals it can never wipe or log out on a normal unlock
    @JvmStatic
    fun check(activity: Any?, passcode: String): Boolean {
        if (activity is LaunchActivity) {
            for (a in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
                if (!UserConfig.getInstance(a).isClientActivated) continue
                if (hasPasscodeForAccount(a) && verify(a, passcode)) {
                    activity.switchToAccount(a, true)
                    return true
                }
            }
        }
        if (SharedConfig.checkPasscode(passcode)) return true
        if (DuressHelper.matches(passcode)) {
            DuressHelper.trigger()
            return true
        }
        if (hasPasscodeForAccount(PANIC_ACCOUNT) && verify(PANIC_ACCOUNT, passcode)) {
            for (a in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
                if (UserConfig.getInstance(a).isClientActivated && isAccountAllowPanic(a)) {
                    ArchiveErase.request(a)
                    MessagesController.getInstance(a).performLogout(1)
                }
            }
            return false
        }
        return false
    }

    // entiny: with lock on leave the app locks a second after it goes to the background, whatever the auto-lock delay says
    @JvmStatic
    fun autoLockIn(): Int {
        enableLockOnLeaveOnce()
        if (!desu.inugram.InuConfig.LOCK_ON_LEAVE.value) return SharedConfig.autoLockIn
        // entiny: leaving to pick a photo or file gives a 30 second grace so the app does not lock mid attach
        val picking = pickAt > 0 && android.os.SystemClock.elapsedRealtime() - pickAt < 120_000
        return if (picking) 30 else 1
    }

    // entiny: the owner asked for the app to lock the moment it is left, so it is switched on once when a passcode exists; turning it off later sticks
    private fun enableLockOnLeaveOnce() {
        if (prefs.getBoolean("lockLeaveMigrated", false) || SharedConfig.passcodeHash.isNullOrEmpty()) return
        prefs.edit { putBoolean("lockLeaveMigrated", true) }
        desu.inugram.InuConfig.LOCK_ON_LEAVE.value = true
    }

    @Volatile
    private var pickAt = 0L

    @JvmStatic
    fun onExternalPick() {
        pickAt = android.os.SystemClock.elapsedRealtime()
    }

    // entiny: telegram only offers the fingerprint with a strong sensor and a ready keystore key; otherwise the button did nothing, so any enrolled biometric is accepted
    @JvmStatic
    fun fingerprintFallback(activity: android.app.Activity?, view: org.telegram.ui.Components.PasscodeView) {
        if (activity !is androidx.fragment.app.FragmentActivity || !BiometricHelper.canAuthenticate()) return
        BiometricHelper.gate(activity, true, { view.inu_fingerprintDone() }, null)
    }

    @JvmStatic
    fun matchesAccount(account: Int, passcode: String): Boolean = hasPasscodeForAccount(account) && verify(account, passcode)

    private fun verify(account: Int, passcode: String): Boolean =
        SecretHash.verify(prefs, "passcodeHash$account", "passcodeSalt$account", passcode)

    @JvmStatic
    fun handleSetupSubmit(activity: PasscodeActivity, passcode: String): Boolean {
        if (activity.inu_account == -1) return false
        val kind = if (activity.inu_account == PANIC_ACCOUNT) CodeClash.Kind.PANIC else CodeClash.Kind.ACCOUNT
        if (CodeClash.reject(activity, passcode, kind, activity.inu_account)) return true
        setForAccount(passcode, activity.inu_account)
        AndroidUtilities.hideKeyboard(activity.fragmentView)
        activity.finishFragment()
        return true
    }

    @JvmStatic
    fun setForAccount(passcode: String, account: Int) {
        SecretHash.store(prefs, "passcodeHash$account", "passcodeSalt$account", passcode)
    }

    @JvmStatic
    fun clearAll() {
        prefs.edit { clear() }
    }

    @JvmStatic
    fun removeForAccount(account: Int) {
        val wasHidden = isAccountHiddenByPasscode(account)
        prefs.edit {
            remove("passcodeHash$account")
            remove("passcodeSalt$account")
            remove("hide$account")
            remove("allowPanic$account")
        }
        if (wasHidden) onHiddenChanged(account, false)
    }

    @JvmStatic
    fun hasPasscodeForAccount(account: Int): Boolean =
        prefs.contains("passcodeHash$account") && prefs.contains("passcodeSalt$account")

    @JvmStatic
    fun isAccountHiddenByPasscode(account: Int): Boolean =
        hasPasscodeForAccount(account) && prefs.getBoolean("hide$account", false)

    @JvmStatic
    fun isAccountHidden(account: Int): Boolean {
        if (ParanoiaHelper.hidesOtherAccounts() && account != UserConfig.selectedAccount) return true
        return isAccountHiddenByPasscode(account)
    }

    // entiny: lock so passcode screen gates hidden accounts when the active account logs out
    @JvmStatic
    fun lockIfHiddenAccountsLeft(): Boolean {
        val hasHidden = (0 until UserConfig.MAX_ACCOUNT_COUNT).any {
            UserConfig.getInstance(it).isClientActivated && isAccountHiddenByPasscode(it)
        }
        if (!hasHidden) return false
        SharedConfig.appLocked = true
        SharedConfig.saveConfig()
        return true
    }

    fun setAccountHidden(account: Int, hide: Boolean) {
        prefs.edit { putBoolean("hide$account", hide) }
        onHiddenChanged(account, hide)
    }

    // entiny: a hidden account leaves no notification groups, badge count or system account behind, and they come back when it is shown
    private fun onHiddenChanged(account: Int, hidden: Boolean) {
        if (!UserConfig.getInstance(account).isClientActivated) return
        NotificationsController.getInstance(account).inu_onHiddenChanged(hidden)
        ContactsController.getInstance(account).checkAppAccount()
    }

    /** accounts a picker or a notification may name */
    @JvmStatic
    fun listedAccountCount(): Int =
        (0 until UserConfig.MAX_ACCOUNT_COUNT).count { UserConfig.getInstance(it).isClientActivated && !isAccountHidden(it) }

    /** a login that matches a hidden account asks for its passcode instead of naming it as logged in */
    @JvmStatic
    fun openFromLogin(fragment: BaseFragment, account: Int): Boolean {
        if (!isAccountHiddenByPasscode(account) || account == UserConfig.selectedAccount) return false
        val activity = fragment.parentActivity as? LaunchActivity ?: return false
        val input = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine()
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(getString(R.string.EnterYourPasscode))
            .setView(input)
            .setPositiveButton(getString(R.string.OK)) { _, _ ->
                if (verify(account, input.text.toString())) {
                    activity.switchToAccount(account, true)
                    fragment.finishFragment()
                } else {
                    fragment.showDialog(
                        AlertDialog.Builder(activity)
                            .setTitle(getString(R.string.AppName))
                            .setMessage(getString(R.string.AccountAlreadyLoggedIn))
                            .setPositiveButton(getString(R.string.OK), null)
                            .create()
                    )
                }
            }
            .setNegativeButton(getString(R.string.Cancel), null)
            .create()
        fragment.showDialog(dialog)
        return true
    }

    fun isAccountAllowPanic(account: Int): Boolean = prefs.getBoolean("allowPanic$account", true)

    fun setAccountAllowPanic(account: Int, allow: Boolean) {
        prefs.edit { putBoolean("allowPanic$account", allow) }
    }

    fun hasPanicCode(): Boolean = hasPasscodeForAccount(PANIC_ACCOUNT)

    fun isSettingsHidden(): Boolean = prefs.getBoolean("hideSettings", false)

    fun setSettingsHidden(hide: Boolean) {
        prefs.edit { putBoolean("hideSettings", hide) }
    }

    fun getSettingsKey(): String {
        prefs.getString("settingsHash", null)?.takeIf { it.isNotEmpty() }?.let { return it }
        val bytes = ByteArray(8).also { Utilities.random.nextBytes(it) }
        val hash = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        prefs.edit { putString("settingsHash", hash) }
        return hash
    }

    @JvmStatic
    fun tryHandleDeepLink(activity: LaunchActivity, intent: Intent?): Boolean {
        val uri = intent?.data ?: return false
        if (AndroidUtilities.needShowPasscode(true) || SharedConfig.isWaitingForPasscodeEnter) return false
        val (host, key) = when (uri.scheme) {
            "tg" -> (uri.host ?: return false) to (uri.pathSegments.firstOrNull() ?: uri.getQueryParameter("key"))
            "http", "https" -> {
                if (uri.host != "t.me" && uri.host != "telegram.me") return false
                val segs = uri.pathSegments
                if (segs.size < 2) return false
                segs[0] to segs[1]
            }

            else -> return false
        }
        val gate = desu.inugram.helpers.identity.DevIdentity.updatesChannel().let { if (it.isEmpty()) "settings" else it + "Settings" }
        if (!host.equals(gate, ignoreCase = true) && !host.equals("entinySettings", ignoreCase = true) && !host.equals("inusettings", ignoreCase = true) && !host.equals("settings", ignoreCase = true)) return false
        if (key.isNullOrEmpty() || key != getSettingsKey()) return false
        activity.actionBarLayout.presentFragment(PasscodeSettingsActivity())
        return true
    }
}
