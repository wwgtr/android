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
