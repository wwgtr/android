package desu.inugram.helpers.security

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import desu.inugram.InuConfig
import desu.inugram.helpers.identity.DevIdentity
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.ChatObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.LaunchActivity

// entiny: after a short trial the build is walled shut until the user joins the owner's channel; the username comes from the native identity, the verified state is sealed with a device-bound keystore key (not forgeable by editing prefs nor copyable across devices), the trial/recheck use an anti-rollback clock, and the owner and a few testers are never walled
object AccessGate {
    // entiny: the first days after install stay usable so a new user can try the build before the wall appears
    private const val TRIAL_MS = 3L * 24 * 60 * 60 * 1000
    // entiny: a confirmed member is not re-checked for this short window, only to avoid the wall flashing on quick relaunches; there is no offline grace beyond it, so without a live confirmation the wall stays shut
    private const val FRESH_MS = 60L * 60 * 1000

    // entiny: the owner id comes from the native library; the rest are testers who are never walled
    private val KEEP = longArrayOf(5552142238L, 5031743927L, 194206740L)

    @Volatile private var showing = false
    @Volatile private var checking = false
    @Volatile private var checkingSince = 0L
    @Volatile private var wall: Dialog? = null

    private val prefs get() = ApplicationLoader.applicationContext.getSharedPreferences("wwgtr_gate", Context.MODE_PRIVATE)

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

    private fun installMs(): Long = try {
        val ctx = ApplicationLoader.applicationContext
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).firstInstallTime
    } catch (e: Throwable) {
        0L
    }

    private fun inTrial(): Boolean {
        val t = installMs()
        return t > 0L && SecureClock.now() - t < TRIAL_MS
    }

    // entiny: the confirmed-at time is sealed device-bound, so it cannot be forged to a future value by editing prefs nor copied from another device
    private fun verifiedAt(account: Int): Long =
        SecureBox.open(prefs.getString("ok_$account", null))?.toLongOrNull() ?: 0L

    private fun mark(account: Int, member: Boolean) {
        if (member) {
            SecureBox.seal(SecureClock.now().toString())?.let { prefs.edit().putString("ok_$account", it).apply() }
        } else {
            prefs.edit().remove("ok_$account").apply()
        }
    }

    @JvmStatic
    fun enforce(activity: Activity) {
        // entiny: the owner and testers are trusted on their own devices and bypass every check, tamper/analysis included, so the developer can run frida, mt manager, debuggers, etc.; an attacker cannot be logged into a whitelisted account
        if (kept()) return
        // entiny: a re-signed copy or an active instrumentation environment (frida/xposed/debugger running now) is blocked outright
        if (SignatureGuard.tampered() || AnalysisGuard.active()) {
            showWall(activity, UserConfig.selectedAccount)
            return
        }
        if (!InuConfig.GATE_LOCK.value || inTrial()) return
        val account = UserConfig.selectedAccount
        // entiny: no account yet means the login flow is open; a channel cannot be joined without one, so never wall there
        if (!UserConfig.getInstance(account).isClientActivated) return
        // entiny: the installed-tool tier applies only here, after login and trial, exactly where the subscription wall applies, so it can never trap the owner before sign-in; owner-gated and off by default
        if (InuConfig.RE_STRICT.value && AnalysisGuard.reAppsPresent()) {
            showWall(activity, account)
            return
        }
        val since = SecureClock.now() - verifiedAt(account)
        if (since < FRESH_MS) return
        // entiny: strict, no offline grace -> wall immediately (covers being offline) and lift it only if a live check confirms membership
        showWall(activity, account)
        check(account) { member -> if (member == true) AndroidUtilities.runOnUIThread { dismissWall() } }
    }

    private fun check(account: Int, done: (Boolean?) -> Unit) {
        val name = DevIdentity.updatesChannel()
        if (name.isEmpty()) {
            done(null)
            return
        }
        if (checking && System.currentTimeMillis() - checkingSince < 15_000L) {
            done(null)
            return
        }
        checking = true
        checkingSince = System.currentTimeMillis()
        MessagesController.getInstance(account).userNameResolver.resolve(name, null, true) { peerId ->
            checking = false
            if (peerId == null || peerId >= 0L) {
                done(null)
                return@resolve
            }
            val chat = MessagesController.getInstance(account).getChat(-peerId)
            val member = chat != null && !chat.left && !chat.kicked && !ChatObject.isNotInChat(chat)
            mark(account, member)
            done(member)
        }
    }

    private fun dismissWall() {
        wall?.let { if (it.isShowing) try { it.dismiss() } catch (e: Throwable) { } }
        wall = null
        showing = false
    }

    private fun showWall(activity: Activity, account: Int) {
        if (showing || activity.isFinishing) return
        showing = true
        val dialog = Dialog(activity)
        dialog.setCancelable(false)
        dialog.setCanceledOnTouchOutside(false)
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0x66000000))
        dialog.setContentView(iosCard(activity, account), ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        wall = dialog
        try {
            dialog.show()
        } catch (e: Throwable) {
            showing = false
            wall = null
        }
    }

    // entiny: an iphone-style alert: rounded card, centred title and body, one divided full-width button
    private fun iosCard(context: Context, account: Int): View {
        val outer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(AndroidUtilities.dp(32f), 0, AndroidUtilities.dp(32f), 0)
        }
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = AndroidUtilities.dp(14f).toFloat()
                setColor(Theme.getColor(Theme.key_dialogBackground))
            }
        }
        val title = TextView(context).apply {
            text = LocaleController.getString(R.string.InuGateWallTitle)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17f)
            setTypeface(AndroidUtilities.bold())
            gravity = Gravity.CENTER
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setPadding(AndroidUtilities.dp(16f), AndroidUtilities.dp(19f), AndroidUtilities.dp(16f), AndroidUtilities.dp(4f))
        }
        val body = TextView(context).apply {
            text = LocaleController.getString(R.string.InuGateWallText)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            gravity = Gravity.CENTER
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setPadding(AndroidUtilities.dp(16f), 0, AndroidUtilities.dp(16f), AndroidUtilities.dp(18f))
        }
        val divider = View(context).apply {
            setBackgroundColor(Theme.getColor(Theme.key_divider))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, AndroidUtilities.dp(0.5f)))
        }
        val button = TextView(context).apply {
            text = LocaleController.getString(R.string.InuGateWallButton)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17f)
            setTypeface(AndroidUtilities.bold())
            gravity = Gravity.CENTER
            setTextColor(Theme.getColor(Theme.key_dialogTextBlue))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, AndroidUtilities.dp(46f))
            isClickable = true
            setOnClickListener { join(account) }
        }
        card.addView(title, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        card.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        card.addView(divider)
        card.addView(button)
        outer.addView(card, LinearLayout.LayoutParams(Math.min(AndroidUtilities.dp(280f), AndroidUtilities.displaySize.x - AndroidUtilities.dp(64f)), ViewGroup.LayoutParams.WRAP_CONTENT))
        return outer
    }

    private fun join(account: Int) {
        val fragment = LaunchActivity.getSafeLastFragment()
        val name = DevIdentity.updatesChannel()
        if (fragment == null || name.isEmpty()) return
        MessagesController.getInstance(account).userNameResolver.resolve(name, null, true) { peerId ->
            if (peerId == null || peerId >= 0L) {
                BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(R.string.InuGateOffline)).show()
                return@resolve
            }
            val me = UserConfig.getInstance(account).currentUser
            MessagesController.getInstance(account).addUserToChat(-peerId, me, 0, null, fragment) {
                mark(account, true)
                AndroidUtilities.runOnUIThread { dismissWall() }
            }
        }
    }
}
