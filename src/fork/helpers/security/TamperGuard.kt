package desu.inugram.helpers.security

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.BuildConfig
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

// entiny: the owner asked for layered protection against a repackaged or edited build. the anchor is the signing certificate: any change to the app's code or resources breaks its signature, so the editor must resign with another key, which this detects. several independent checks gate the valuable surfaces (settings, uploader, owner identity) so each has to be found and removed separately. a determined reverse-engineer who strips every check and resigns under their own key still ends up with a build that is not the owner's — client-side protection raises the cost, it does not make it impossible.
object TamperGuard {
    private const val PKG = "com.me.wwgtr"
    private const val SALT = "wwgtr-1491392149-guard"

    // entiny: the owner's certificate hash, injected at build time from the INU_SIG_SHA variable; empty means trust the first install's signer
    private val pinned: String get() = BuildConfig.INU_SIG_SHA.trim().lowercase()

    @Volatile
    private var cachedVerdict: Int = 0 // 0 unknown, 1 trusted, 2 untrusted

    private val ctx: Context get() = ApplicationLoader.applicationContext
    private val prefs get() = ctx.getSharedPreferences("wwgtr_guard", Context.MODE_PRIVATE)

    fun certHash(): String? {
        return try {
            val pm = ctx.packageManager
            val signatures = if (Build.VERSION.SDK_INT >= 28) {
                pm.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.apkContentsSigners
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

    private fun packageOk(): Boolean = ctx.packageName == PKG

    // entiny: pinned key must match; with no pin, record the first signer and lock if it ever changes under that install
    private fun signatureOk(): Boolean {
        val cert = certHash() ?: return false
        if (pinned.isNotEmpty()) return cert == pinned
        val seen = prefs.getString("cert", null)
        if (seen == null) {
            prefs.edit().putString("cert", cert).apply()
            return true
        }
        return seen == cert
    }

    // entiny: the main verdict, cached for the process; all layers must pass
    fun trusted(): Boolean {
        cachedVerdict.let { if (it != 0) return it == 1 }
        val ok = packageOk() && signatureOk()
        cachedVerdict = if (ok) 1 else 2
        return ok
    }

    // entiny: whether a pinned key is in force; false means the build still trusts the first signer and a fresh repackage is not stopped
    fun pinnedKey(): Boolean = pinned.isNotEmpty()

    // entiny: binds a cached grant (channel membership, a premium unlock) to this exact signer, so it cannot be copied into a modified build
    fun bind(value: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(((certHash() ?: "0") + SALT).toByteArray(), "HmacSHA256"))
        return mac.doFinal(value.toByteArray()).joinToString("") { "%02x".format(it) }.take(24)
    }
}
