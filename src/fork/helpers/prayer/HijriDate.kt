package desu.inugram.helpers.prayer

import java.util.Calendar
import kotlin.math.floor

// entiny: tabular civil islamic calendar, not a sighting -- it can sit one day off a local announcement
object HijriDate {
    val MONTHS_EN = arrayOf(
        "Muharram", "Safar", "Rabi al-Awwal", "Rabi al-Thani", "Jumada al-Ula", "Jumada al-Akhira",
        "Rajab", "Shaban", "Ramadan", "Shawwal", "Dhu al-Qadah", "Dhu al-Hijjah",
    )

    val MONTHS_AR = arrayOf(
        "محرم", "صفر", "ربيع الأول", "ربيع الآخر", "جمادى الأولى", "جمادى الآخرة",
        "رجب", "شعبان", "رمضان", "شوال", "ذو القعدة", "ذو الحجة",
    )

    data class Date(val year: Int, val month: Int, val day: Int) {
        fun monthName(arabic: Boolean): String =
            (if (arabic) MONTHS_AR else MONTHS_EN).getOrElse(month - 1) { "" }
    }

    fun gregorianToJulianDay(year: Int, month: Int, day: Int): Long {
        var y = year
        var m = month
        if (m <= 2) {
            y -= 1
            m += 12
        }
        val a = floor(y / 100.0)
        val b = 2 - a + floor(a / 4.0)
        return (floor(365.25 * (y + 4716)) + floor(30.6001 * (m + 1)) + day + b - 1524.5).toLong() + 1
    }

    @JvmStatic
    fun fromGregorian(year: Int, month: Int, day: Int, adjustDays: Int = 0): Date {
        val jd = gregorianToJulianDay(year, month, day) + adjustDays
        var l = jd - 1948440L + 10632L
        val n = (l - 1) / 10631L
        l -= 10631L * n
        val j = (l - 1) / 354L
        val jj = ((10985L - l) / 5316L) * ((50L * l) / 17719L) + (l / 5670L) * ((43L * l) / 15238L)
        l = l - ((30L - jj) / 15L) * ((17719L * jj) / 50L) - (jj / 16L) * ((15238L * jj) / 43L) + 29L
        val hMonth = ((24L * l) / 709L).toInt()
        val hDay = (l - (709L * hMonth) / 24L).toInt()
        val hYear = (30L * n + j - 29L).toInt()
        return Date(hYear, hMonth, hDay)
    }

    @JvmStatic
    @JvmOverloads
    fun today(adjustDays: Int = 0): Date {
        val now = Calendar.getInstance()
        return fromGregorian(now.get(Calendar.YEAR), now.get(Calendar.MONTH) + 1, now.get(Calendar.DAY_OF_MONTH), adjustDays)
    }

    @JvmStatic
    @JvmOverloads
    fun format(date: Date, arabic: Boolean, withYear: Boolean = true): String =
        if (withYear) "${date.day} ${date.monthName(arabic)} ${date.year}" else "${date.day} ${date.monthName(arabic)}"
}
