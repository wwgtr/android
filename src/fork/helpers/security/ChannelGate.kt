package desu.inugram.helpers.security

import android.content.Context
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

// entiny: the build's settings open only for members of the owner's channel; the username is stored scrambled and checked against its hash, so an edited name locks the settings instead of moving them to another channel
object ChannelGate {
    private val SCRAMBLED = intArrayOf(35, 18, 4, 28, 49, 94, 93)
    private const val SEAL = "b907b4aebb8e8154860060a864863023"
    private const val KEY = "wwgtr-1491392149"
    private const val FRESH_MS = 6L * 60 * 60 * 1000
    private const val OFFLINE_GRACE_MS = 7L * 24 * 60 * 60 * 1000

    @Volatile
    private var checking = false

    private val prefs get() = ApplicationLoader.applicationContext.getSharedPreferences("wwgtr_gate", Context.MODE_PRIVATE)

    // entiny: the cached membership is bound to this install's signer, so a resigned build cannot carry a verified state across
    private fun sign(value: String): String = TamperGuard.bind("$KEY:$value")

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
        if (name == null || !TamperGuard.trusted()) {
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
        if (checking) return
        checking = true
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
        BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(R.string.InuGateTampered)).show()
    }
}
