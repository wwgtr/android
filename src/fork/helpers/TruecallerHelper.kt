package desu.inugram.helpers

import android.content.Context
import org.telegram.PhoneFormat.PhoneFormat
import org.telegram.messenger.UserConfig
import org.telegram.messenger.browser.Browser
import java.util.Locale

// entiny: a number already visible in a chat or profile opens on truecaller's own search page, where the user looks it up with their own account; nothing is fetched in the app
object TruecallerHelper {
    @JvmStatic
    fun open(context: Context?, phone: String?, account: Int) {
        if (context == null || phone.isNullOrBlank()) return
        val international = phone.trim().startsWith("+") || phone.trim().startsWith("00")
        var digits = PhoneFormat.stripExceptNumbers(phone)
        if (digits.startsWith("00")) digits = digits.substring(2)
        if (digits.isEmpty()) return
        var country: String? = null
        var national = digits
        val info = if (international) PhoneFormat.getInstance().findCallingCodeInfo(digits) else null
        if (info != null && info.countries.isNotEmpty()) {
            country = info.countries[0]
            national = digits.substring(info.callingCode.length)
        } else {
            country = ownCountry(account)
            national = digits.trimStart('0')
        }
        if (country.isNullOrEmpty() || national.isEmpty()) return
        Browser.openUrl(context, "https://www.truecaller.com/search/${country.lowercase(Locale.US)}/$national")
    }

    private fun ownCountry(account: Int): String? {
        val phone = UserConfig.getInstance(account).currentUser?.phone ?: return null
        val info = PhoneFormat.getInstance().findCallingCodeInfo(PhoneFormat.stripExceptNumbers(phone)) ?: return null
        return info.countries.firstOrNull()
    }
}
