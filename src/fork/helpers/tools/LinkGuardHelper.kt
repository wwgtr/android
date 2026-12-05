package desu.inugram.helpers.tools

import android.content.Context
import android.net.Uri
import desu.inugram.InuConfig
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog

// entiny: warns before opening punycode hosts, url shorteners and domains a couple of letters away from a known brand
object LinkGuardHelper {
    private val BRANDS = listOf(
        "telegram", "google", "gmail", "youtube", "facebook", "instagram", "whatsapp", "apple", "icloud",
        "microsoft", "outlook", "paypal", "binance", "amazon", "netflix", "twitter", "tiktok", "snapchat",
        "github", "steam", "coinbase", "zaincash", "asiacell", "fastpay", "qicard",
    )
    private val SHORTENERS = setOf(
        "bit.ly", "tinyurl.com", "t.co", "goo.gl", "is.gd", "cutt.ly", "rb.gy", "shorturl.at", "ow.ly", "rebrand.ly", "tiny.cc",
    )
    private val SAFE_HOSTS = setOf("t.me", "telegram.me", "telegram.org", "telegra.ph", "telesco.pe")

    @Volatile
    private var allowedOnce: String? = null

    // entiny: true means the open was stopped here and the dialog will resume it if the user agrees
    @JvmStatic
    fun intercept(context: Context?, uri: Uri?, proceed: Runnable): Boolean {
        if (!InuConfig.LINK_GUARD.value || context == null || uri == null) return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "http" && scheme != "https") return false
        val url = uri.toString()
        if (allowedOnce == url) {
            allowedOnce = null
            return false
        }
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return false
        if (host in SAFE_HOSTS) return false
        val reason = reasonFor(host) ?: return false
        return try {
            AlertDialog.Builder(context)
                .setTitle(LocaleController.getString(R.string.InuLinkGuardTitle))
                .setMessage("$host\n\n$reason")
                .setPositiveButton(LocaleController.getString(R.string.InuLinkGuardOpen)) { _, _ ->
                    allowedOnce = url
                    proceed.run()
                }
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                .show()
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun reasonFor(host: String): String? {
        if (host.split('.').any { it.startsWith("xn--") }) return LocaleController.getString(R.string.InuLinkGuardPunycode)
        if (host in SHORTENERS) return LocaleController.getString(R.string.InuLinkGuardShort)
        if (host.any { it.code > 127 }) return LocaleController.getString(R.string.InuLinkGuardPunycode)
        val labels = host.split('.')
        val registrable = if (labels.size >= 2) labels[labels.size - 2] else host
        for (brand in BRANDS) {
            if (registrable == brand) return null
            val word = registrable.replace("-", "")
            val hyphenated = registrable.startsWith("$brand-") || registrable.endsWith("-$brand") || registrable.contains("-$brand-")
            if (word != brand && (distance(word, brand) in 1..2 && brand.length >= 5 || hyphenated)) {
                return LocaleController.formatString(R.string.InuLinkGuardLookalike, brand)
            }
        }
        return null
    }

    private fun distance(a: String, b: String): Int {
        if (kotlin.math.abs(a.length - b.length) > 2) return 99
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val tmp = dp[j]
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return dp[b.length]
    }
}
