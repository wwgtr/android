package desu.inugram.helpers.security

import android.content.pm.PackageManager
import android.os.Build
import org.telegram.messenger.ApplicationLoader
import java.security.MessageDigest

// entiny: single source of truth for "was this apk signed by the owner's key". a reverse-engineer who edits the apk must strip the signature and re-sign with their own key, which changes the signing certificate; pinning the owner's cert hash here lets the whole app detect a re-signed/repackaged copy
object SignatureGuard {
    // entiny: SHA-256 of the owner's RELEASE signing certificate, lowercase hex, no colons.
    //  empty = NOT pinned yet, so nothing is enforced (today's unsigned builds accept any signer).
    //  a certificate hash is public information; the SECRET that makes this work is the private signing key.
    //  set this only after releases are signed with a stable key kept out of the repo, then every
    //  re-signed or repackaged copy (changed credits, stripped gate, etc.) is detected as tampered.
    const val EXPECTED_CERT = ""

    // entiny: SHA-256 of the certificate that signed the running install
    fun certHash(): String? = try {
        val ctx = ApplicationLoader.applicationContext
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

    // entiny: true only when a cert is pinned AND this copy was signed by a different key; with no pin it is always false (no false lockouts)
    fun tampered(): Boolean {
        if (EXPECTED_CERT.isEmpty()) return false
        val c = certHash() ?: return true
        return !c.equals(EXPECTED_CERT, ignoreCase = true)
    }
}
