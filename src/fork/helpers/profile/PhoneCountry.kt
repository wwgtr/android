package desu.inugram.helpers.profile

import org.telegram.PhoneFormat.PhoneFormat
import org.telegram.messenger.LocaleController
import java.util.Locale

// entiny: a number already shown on a profile also tells its country; the calling code is resolved to a country name and flag, nothing is fetched
object PhoneCountry {
    @JvmStatic
    fun describe(phone: String?): String? {
        if (phone.isNullOrBlank()) return null
        val digits = PhoneFormat.stripExceptNumbers(phone)
        if (digits.isEmpty()) return null
        val info = PhoneFormat.getInstance().findCallingCodeInfo(digits) ?: return null
        val iso = info.countries.firstOrNull()?.uppercase(Locale.US) ?: return null
        if (iso.length != 2) return null
        val name = Locale("", iso).getDisplayCountry(LocaleController.getInstance().getCurrentLocale() ?: Locale.US).ifBlank { iso }
        return flag(iso) + " " + name
    }

    private fun flag(iso: String): String {
        val a = Character.codePointAt(iso, 0) - 'A'.code + 0x1F1E6
        val b = Character.codePointAt(iso, 1) - 'A'.code + 0x1F1E6
        return String(Character.toChars(a)) + String(Character.toChars(b))
    }
}
