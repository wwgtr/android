package desu.inugram.helpers.security

import android.app.Activity
import desu.inugram.helpers.identity.DevIdentity
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.browser.Browser
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.AlertDialog
import java.util.Calendar

// entiny: this build is a time-limited test; after the cutoff it stops opening for everyone except the listed ids, with a notice to get the new version from the channel
object BetaExpiry {
    // entiny: expires at the start of 2027-01-10 in the device's local time
    private val CUTOFF_MS: Long = Calendar.getInstance().apply {
        clear()
        set(2027, Calendar.JANUARY, 10, 0, 0, 0)
    }.timeInMillis

    // entiny: the owner id comes from the native library; the rest are the other testers who keep access past the cutoff
    private val KEEP = longArrayOf(5552142238L, 5031743927L, 194206740L)

    @Volatile
    private var showing = false

    private fun kept(): Boolean {
        val owner = DevIdentity.devId
        for (a in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
            val config = UserConfig.getInstance(a)
            if (!config.isClientActivated) continue
            val id = config.clientUserId
            if ((owner != 0L && id == owner) || id in KEEP) return true
        }
        return false
    }

    // entiny: the owner and testers bypass everything on their own devices; otherwise anti-rollback clock (date rollback cannot revive the build) and a re-signed or instrumented copy is treated as expired
    private fun expired(): Boolean {
        if (kept()) return false
        return SignatureGuard.tampered() || AnalysisGuard.active() || SecureClock.now() >= CUTOFF_MS
    }

    @JvmStatic
    fun enforce(activity: Activity) {
        if (showing || !expired()) return
        showing = true
        AndroidUtilities.runOnUIThread {
            val dialog = AlertDialog.Builder(activity)
                .setTitle(LocaleController.getString(R.string.InuBetaExpiredTitle))
                .setMessage(LocaleController.getString(R.string.InuBetaExpiredText))
                .setPositiveButton(LocaleController.getString(R.string.InuBetaExpiredButton)) { _, _ ->
                    val channel = DevIdentity.updatesChannel()
                    if (channel.isNotEmpty()) Browser.openUrl(activity, "https://t.me/$channel")
                    showing = false
                    enforce(activity)
                }
                .create()
            dialog.setCanceledOnTouchOutside(false)
            dialog.setCancelable(false)
            dialog.show()
        }
    }
}
