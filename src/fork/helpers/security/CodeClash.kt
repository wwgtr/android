package desu.inugram.helpers.security

import desu.inugram.helpers.dialogs.SecretHideHelper
import desu.inugram.ui.disguise.CalculatorGate
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.SharedConfig
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory

// entiny: every secret code must be unique, a duress, panic, hidden, decoy or calculator code equal to another code would trigger the wrong action
object CodeClash {
    enum class Kind { PASSCODE, DURESS, PANIC, HIDDEN, DECOY, CALCULATOR, PARANOIA_EXIT, ACCOUNT }

    fun clashes(code: String, self: Kind, selfAccount: Int = -1): Boolean {
        val c = code.trim()
        if (c.isEmpty()) return false
        return runCatching {
            (self != Kind.PASSCODE && SharedConfig.passcodeHash.isNotEmpty() && SharedConfig.checkPasscode(c)) ||
                (self != Kind.DURESS && DuressHelper.matches(c)) ||
                (self != Kind.PANIC && PasscodeHelper.matchesAccount(PasscodeHelper.PANIC_ACCOUNT, c)) ||
                (self != Kind.HIDDEN && SecretHideHelper.matches(c)) ||
                (self != Kind.DECOY && SecretHideHelper.matchesDecoyCode(c)) ||
                (self != Kind.CALCULATOR && CalculatorGate.matches(c)) ||
                (self != Kind.PARANOIA_EXIT && ParanoiaHelper.matchesExitCodeAlways(c)) ||
                (0 until UserConfig.MAX_ACCOUNT_COUNT).any { a -> !(self == Kind.ACCOUNT && a == selfAccount) && PasscodeHelper.matchesAccount(a, c) }
        }.getOrDefault(false)
    }

    // entiny: shows the error bulletin and returns true when the code is taken
    fun reject(fragment: BaseFragment?, code: String, self: Kind, selfAccount: Int = -1): Boolean {
        if (!clashes(code, self, selfAccount)) return false
        fragment?.let { BulletinFactory.of(it).createErrorBulletin(LocaleController.getString(R.string.InuCodeClash)).show() }
        return true
    }
}
