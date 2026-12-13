package desu.inugram.helpers.security

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.ChatObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.LaunchActivity
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

// entiny: the build's settings open only for members of the owner's channel; the username is stored scrambled and checked against its hash, so an edited name locks the settings instead of moving them to another channel
object ChannelGate {
    private val SCRAMBLED = intArrayOf(35, 18, 4, 28, 49, 94, 93)
    private const val SEAL = "b907b4aebb8e8154860060a864863023"
    // entiny: the key carries the owner id, which now comes only from the native library, so the repo holds no readable id or channel name
    private val KEY: String get() = "wwgtr-" + desu.inugram.helpers.identity.DevIdentity.devId
    private const val FRESH_MS = 6L * 60 * 60 * 1000
    private const val OFFLINE_GRACE_MS = 7L * 24 * 60 * 60 * 1000

    // entiny: the sha-256 of the owner's signing certificate; empty means trust the first install's signer and lock if it ever changes (set this to pin one key)
    private val EXPECTED_CERT get() = SignatureGuard.EXPECTED_CERT

    @Volatile
    private var checking = false
    @Volatile
    private var checkingSince = 0L

    private val prefs get() = ApplicationLoader.applicationContext.getSharedPreferences("wwgtr_gate", Context.MODE_PRIVATE)

    // entiny: the certificate that signed this install; a reverse-engineer who edits the app must resign it with another key, which changes this value
    private fun certHash(): String? {
        return try {
            val ctx = ApplicationLoader.applicationContext
            val pm = ctx.packageManager
            val signatures = if (Build.VERSION.SDK_INT >= 28) {
                val info = pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                info.signingInfo?.apkContentsSigners
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNATURES).signatures
            }
            val first = signatures?.firstOrNull() ?: return null
            MessageDigest.getInstance("SHA-256").digest(first.toByteArray()).joinToString("") { "%02x".format(it) }
        } catch (e: Throwable) {
            null
        }
    }

    // entiny: only a pinned EXPECTED_CERT locks a resigned copy; pinning the first signer locked the owner out after a reinstall or a restored backup, and a repacked copy pinned its own key anyway
    private fun signatureOk(): Boolean {
        if (EXPECTED_CERT.isEmpty()) {
            if (prefs.contains("cert")) prefs.edit().remove("cert").apply()
            return true
        }
        val cert = certHash() ?: return false
        return cert.equals(EXPECTED_CERT, ignoreCase = true)
    }

    // entiny: the cached membership is signed with a key tied to the cert, so a resigned build cannot carry a verified state across
    private fun sign(value: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(((certHash() ?: "x") + KEY).toByteArray(), "HmacSHA256"))
        return mac.doFinal(value.toByteArray()).joinToString("") { "%02x".format(it) }.take(24)
    }

    private fun username(): String? {
        val name = String(CharArray(SCRAMBLED.size) { i -> (SCRAMBLED[i] xor KEY[i % KEY.length].code).toChar() })
        val digest = MessageDigest.getInstance("SHA-256").digest(name.lowercase().toByteArray()).joinToString("") { "%02x".format(it) }
        return if (digest.startsWith(SEAL)) name else null
    }

    private fun verifiedAt(account: Int): Long {
        val token = prefs.getString("ok_$account", null) ?: return 0L
        val at = token.substringBefore('|', "").toLongOrNull() ?: return 0L
        return if (token.substringAfter('|', "") == sign("$account:$at")) at else 0L
    }

    private fun mark(account: Int, member: Boolean) {
        prefs.edit().apply {
            if (member) {
                val at = System.currentTimeMillis()
                putString("ok_$account", "$at|${sign("$account:$at")}")
            } else remove("ok_$account")
        }.apply()
    }

    // entiny: called when a settings page is created; false keeps the page closed and asks the user to join
    @JvmStatic
    fun allow(fragment: BaseFragment?): Boolean {
        val account = fragment?.currentAccount ?: UserConfig.selectedAccount
        val name = username()
        if (name == null || !signatureOk()) {
            AndroidUtilities.runOnUIThread { tampered() }
            return false
        }
        val since = System.currentTimeMillis() - verifiedAt(account)
        if (since < FRESH_MS) return true
        if (since < OFFLINE_GRACE_MS) {
            check(account, name, silent = true) { }
            return true
        }
        AndroidUtilities.runOnUIThread { prompt(account, name) }
        return false
    }

    private fun check(account: Int, name: String, silent: Boolean, done: (Boolean?) -> Unit) {
        // entiny: a lookup that never answered used to leave checking set forever, so every later tap did nothing
        if (checking && System.currentTimeMillis() - checkingSince < 15_000L) {
            if (!silent) done(null)
            return
        }
        checking = true
        checkingSince = System.currentTimeMillis()
        MessagesController.getInstance(account).userNameResolver.resolve(name, null, true) { peerId ->
            checking = false
            if (peerId == null || peerId == 0L || peerId > 0) {
                done(null)
                return@resolve
            }
            val chat = MessagesController.getInstance(account).getChat(-peerId)
            val member = chat != null && !chat.left && !chat.kicked && !ChatObject.isNotInChat(chat)
            mark(account, member)
            if (!member && !silent) done(false) else done(member)
        }
    }

    private fun prompt(account: Int, name: String) {
        val fragment = LaunchActivity.getSafeLastFragment() ?: return
        val ctx = fragment.parentActivity ?: return
        AlertDialog.Builder(ctx, fragment.resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuGateTitle))
            .setMessage(LocaleController.getString(R.string.InuGateText))
            .setPositiveButton(LocaleController.getString(R.string.InuGateJoin)) { _, _ -> join(account, name) }
            .setNeutralButton(LocaleController.getString(R.string.InuGateCheck)) { _, _ -> recheck(account, name) }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }

    private fun join(account: Int, name: String) {
        val fragment = LaunchActivity.getSafeLastFragment() ?: return
        MessagesController.getInstance(account).userNameResolver.resolve(name, null, true) { peerId ->
            if (peerId == null || peerId >= 0L) {
                BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(R.string.InuGateOffline)).show()
                return@resolve
            }
            val me = UserConfig.getInstance(account).currentUser
            MessagesController.getInstance(account).addUserToChat(-peerId, me, 0, null, fragment) {
                mark(account, true)
                AndroidUtilities.runOnUIThread { openSettings() }
            }
        }
    }

    private fun recheck(account: Int, name: String) {
        check(account, name, silent = false) { member ->
            val fragment = LaunchActivity.getSafeLastFragment() ?: return@check
            when (member) {
                true -> openSettings()
                false -> prompt(account, name)
                null -> BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(R.string.InuGateOffline)).show()
            }
        }
    }

    private fun openSettings() {
        LaunchActivity.getSafeLastFragment()?.presentFragment(desu.inugram.ui.settings.InuSettingsActivity())
    }

    private fun tampered() {
        val fragment = LaunchActivity.getSafeLastFragment() ?: return
        val ctx = fragment.parentActivity ?: return
        AlertDialog.Builder(ctx, fragment.resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuGateTitle))
            .setMessage(LocaleController.getString(R.string.InuGateTampered))
            .setPositiveButton(LocaleController.getString(R.string.OK), null)
            .show()
    }
}
