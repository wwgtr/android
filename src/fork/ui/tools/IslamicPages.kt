package desu.inugram.ui.tools

import android.text.InputType
import android.view.View
import desu.inugram.InuConfig
import desu.inugram.helpers.InuPrefs
import desu.inugram.helpers.prayer.HijriDate
import desu.inugram.helpers.prayer.PrayerHelper
import desu.inugram.helpers.tools.IslamicData
import desu.inugram.ui.settings.SettingsPageActivity
import desu.inugram.ui.showInputDialog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.browser.Browser
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

// entiny: a hijri month listed day by day beside the gregorian date, occasions marked, with month paging and a date converter
class HijriCalendarActivity : SettingsPageActivity() {
    private var monthShift = 0

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuHijriCalendar)

    private fun firstDayOfShiftedMonth(): Calendar {
        val adjust = InuConfig.HIJRI_ADJUST.value
        val c = Calendar.getInstance()
        var h = HijriDate.fromGregorian(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH), adjust)
        c.add(Calendar.DAY_OF_MONTH, -(h.day - 1))
        var steps = monthShift
        while (steps > 0) {
            c.add(Calendar.DAY_OF_MONTH, 30)
            h = HijriDate.fromGregorian(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH), adjust)
            c.add(Calendar.DAY_OF_MONTH, -(h.day - 1))
            steps--
        }
        while (steps < 0) {
            c.add(Calendar.DAY_OF_MONTH, -1)
            h = HijriDate.fromGregorian(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH), adjust)
            c.add(Calendar.DAY_OF_MONTH, -(h.day - 1))
            steps++
        }
        return c
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        val adjust = InuConfig.HIJRI_ADJUST.value
        val arabic = LocaleController.isRTL
        val want = if (InuConfig.PRAYER_MADHAB.value == PrayerHelper.MADHAB_JAFARI) 1 else 2
        val c = firstDayOfShiftedMonth()
        val first = HijriDate.fromGregorian(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH), adjust)
        items.add(UItem.asButton(ROW_PREV, R.drawable.msg_arrow_back, LocaleController.getString(R.string.InuHijriPrev)))
        items.add(UItem.asButton(ROW_NEXT, R.drawable.msg_arrow_forward, LocaleController.getString(R.string.InuHijriNext)))
        items.add(UItem.asButton(ROW_CONVERT, R.drawable.msg_calendar2, LocaleController.getString(R.string.InuHijriConvert)))
        items.add(UItem.asHeader(first.monthName(arabic) + " " + first.year))
        val today = Calendar.getInstance()
        val fmt = SimpleDateFormat("EEEE d MMMM", LocaleController.getInstance().currentLocale ?: Locale.getDefault())
        var index = 0
        while (index < 30) {
            val h = HijriDate.fromGregorian(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH), adjust)
            if (h.month != first.month) break
            val isToday = c.get(Calendar.YEAR) == today.get(Calendar.YEAR) && c.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR)
            val occasion = IslamicData.OCCASIONS.firstOrNull { it.month == h.month && it.day == h.day && (it.madhab == 0 || it.madhab == want) }
            val title = (if (isToday) "● " else "") + h.day + "  ·  " + fmt.format(c.time)
            items.add(UItem.asButton(ROW_DAY + index, title, occasion?.let { if (arabic) it.ar else it.en } ?: ""))
            c.add(Calendar.DAY_OF_MONTH, 1)
            index++
        }
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuHijriCalendarInfo)))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            ROW_PREV -> { monthShift--; listView?.adapter?.update(true) }
            ROW_NEXT -> { monthShift++; listView?.adapter?.update(true) }
            ROW_CONVERT -> showInputDialog(this, LocaleController.getString(R.string.InuHijriConvert), "2026-12-05") { text ->
                val parts = text.trim().split('-', '/', ' ').mapNotNull { it.toIntOrNull() }
                if (parts.size != 3) return@showInputDialog false
                val h = HijriDate.fromGregorian(parts[0], parts[1], parts[2], InuConfig.HIJRI_ADJUST.value)
                AlertDialog.Builder(parentActivity ?: return@showInputDialog true, resourceProvider)
                    .setTitle(LocaleController.getString(R.string.InuHijriConvert))
                    .setMessage(HijriDate.format(h, LocaleController.isRTL))
                    .setPositiveButton(LocaleController.getString(R.string.OK), null)
                    .show()
                true
            }
        }
    }

    companion object {
        private const val ROW_PREV = 42001
        private const val ROW_NEXT = 42002
        private const val ROW_CONVERT = 42003
        private const val ROW_DAY = 42100
    }
}

// entiny: missed prayers and fasts to make up, one counter each; tap adds, long press removes one made up
class QadaActivity : SettingsPageActivity() {
    private val prefs by lazy { InuPrefs.of("inugram_qada") }
    private val keys = listOf("fajr", "dhuhr", "asr", "maghrib", "isha", "fast")
    private val titles = listOf(R.string.InuPrayerFajr, R.string.InuPrayerDhuhr, R.string.InuPrayerAsr, R.string.InuPrayerMaghrib, R.string.InuPrayerIsha, R.string.InuQadaFast)

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuQada)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuQadaRemaining)))
        keys.forEachIndexed { i, k -> items.add(UItem.asButton(ROW_BASE + i, LocaleController.getString(titles[i]), prefs.getInt(k, 0).toString())) }
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuQadaInfo)))
        items.add(UItem.asButton(ROW_SET, R.drawable.msg_edit, LocaleController.getString(R.string.InuQadaSet)))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (item.id == ROW_SET) {
            val ctx = parentActivity ?: return
            AlertDialog.Builder(ctx, resourceProvider)
                .setTitle(LocaleController.getString(R.string.InuQadaSet))
                .setItems(titles.map { LocaleController.getString(it) as CharSequence }.toTypedArray()) { _, which ->
                    showInputDialog(this, LocaleController.getString(titles[which]), "0", prefs.getInt(keys[which], 0).toString(), inputType = InputType.TYPE_CLASS_NUMBER) { text ->
                        prefs.edit().putInt(keys[which], text.trim().toIntOrNull()?.coerceAtLeast(0) ?: return@showInputDialog false).apply()
                        listView?.adapter?.update(true)
                        true
                    }
                }.show()
            return
        }
        val k = keys.getOrNull(item.id - ROW_BASE) ?: return
        prefs.edit().putInt(k, prefs.getInt(k, 0) + 1).apply()
        listView?.adapter?.update(true)
    }

    override fun onLongClick(item: UItem, view: View, position: Int, x: Float, y: Float): Boolean {
        val k = keys.getOrNull(item.id - ROW_BASE) ?: return false
        prefs.edit().putInt(k, (prefs.getInt(k, 0) - 1).coerceAtLeast(0)).apply()
        listView?.adapter?.update(true)
        return true
    }

    companion object {
        private const val ROW_BASE = 43000
        private const val ROW_SET = 43100
    }
}

// entiny: zakat at 2.5% of savings above the nisab you enter, and khums at a fifth of the yearly surplus; nothing leaves the phone
class ZakatActivity : SettingsPageActivity() {
    private var savings = 0.0
    private var nisab = 0.0
    private var surplus = 0.0

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuZakat)

    private fun fmt(v: Double) = String.format(Locale.US, "%,.2f", v)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuZakatHeader)))
        items.add(UItem.asButton(ROW_SAVINGS, LocaleController.getString(R.string.InuZakatSavings), fmt(savings)))
        items.add(UItem.asButton(ROW_NISAB, LocaleController.getString(R.string.InuZakatNisab), fmt(nisab)))
        val zakat = if (savings >= nisab && savings > 0) savings * 0.025 else 0.0
        items.add(UItem.asButton(ROW_RESULT, R.drawable.msg_select, LocaleController.getString(R.string.InuZakatDue), fmt(zakat)))
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuZakatInfo)))
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuKhumsHeader)))
        items.add(UItem.asButton(ROW_SURPLUS, LocaleController.getString(R.string.InuKhumsSurplus), fmt(surplus)))
        items.add(UItem.asButton(ROW_RESULT + 1, R.drawable.msg_select, LocaleController.getString(R.string.InuKhumsDue), fmt(surplus * 0.2)))
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuKhumsInfo)))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        val title = when (item.id) {
            ROW_SAVINGS -> R.string.InuZakatSavings
            ROW_NISAB -> R.string.InuZakatNisab
            ROW_SURPLUS -> R.string.InuKhumsSurplus
            else -> return
        }
        showInputDialog(this, LocaleController.getString(title), "0", inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL) { text ->
            val v = text.trim().replace(",", "").toDoubleOrNull() ?: return@showInputDialog false
            when (item.id) {
                ROW_SAVINGS -> savings = v
                ROW_NISAB -> nisab = v
                ROW_SURPLUS -> surplus = v
            }
            listView?.adapter?.update(true)
            true
        }
    }

    companion object {
        private const val ROW_SAVINGS = 44001
        private const val ROW_NISAB = 44002
        private const val ROW_SURPLUS = 44003
        private const val ROW_RESULT = 44010
    }
}

// entiny: the duas and deeds of each weekday, today first; a row searches the text on the web instead of shipping long texts that could carry mistakes
class DuasActivity : SettingsPageActivity() {
    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuDuas)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        val today = Calendar.getInstance().get(Calendar.DAY_OF_WEEK)
        val order = (0 until 7).map { ((today - 1 + it) % 7) + 1 }
        for (day in order) {
            val list = IslamicDuas.forDay(day)
            items.add(UItem.asHeader(IslamicDuas.dayName(day) + if (day == today) " ●" else ""))
            list.forEachIndexed { i, name -> items.add(UItem.asButton(ROW_BASE + day * 10 + i, R.drawable.msg_message, name)) }
        }
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuDuasInfo)))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        val id = item.id - ROW_BASE
        val name = IslamicDuas.forDay(id / 10).getOrNull(id % 10) ?: return
        Browser.openUrl(parentActivity ?: return, "https://www.google.com/search?q=" + java.net.URLEncoder.encode(name, "UTF-8"))
    }

    companion object {
        private const val ROW_BASE = 45000
    }
}

object IslamicDuas {
    fun dayName(day: Int): String = java.text.DateFormatSymbols(LocaleController.getInstance().currentLocale ?: Locale.getDefault()).weekdays[day]

    // entiny: day uses Calendar.DAY_OF_WEEK (1 sunday ... 7 saturday); thursday evening carries the friday night deeds
    fun forDay(day: Int): List<String> = when (day) {
        Calendar.SATURDAY -> listOf("دعاء يوم السبت")
        Calendar.SUNDAY -> listOf("دعاء يوم الأحد")
        Calendar.MONDAY -> listOf("دعاء يوم الاثنين")
        Calendar.TUESDAY -> listOf("دعاء يوم الثلاثاء")
        Calendar.WEDNESDAY -> listOf("دعاء يوم الأربعاء")
        Calendar.THURSDAY -> listOf("دعاء يوم الخميس", "دعاء كميل (ليلة الجمعة)")
        Calendar.FRIDAY -> listOf("دعاء يوم الجمعة", "سورة الكهف يوم الجمعة", "دعاء الندبة", "الصلاة على النبي يوم الجمعة")
        else -> emptyList()
    }
}
