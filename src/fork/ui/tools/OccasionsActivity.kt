package desu.inugram.ui.tools

import android.view.View
import desu.inugram.InuConfig
import desu.inugram.helpers.prayer.HijriDate
import desu.inugram.helpers.tools.IslamicData
import desu.inugram.ui.settings.SettingsPageActivity
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

class OccasionsActivity : SettingsPageActivity() {
    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuOccasions)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        val list = IslamicData.upcoming(InuConfig.PRAYER_MADHAB.value, InuConfig.HIJRI_ADJUST.value)
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuOccasionsUpcoming)))
        var id = 1
        for (u in list) {
            val name = if (LocaleController.isRTL) u.occasion.ar else u.occasion.en
            val hijri = "${u.occasion.day} ${HijriDate.Date(0, u.occasion.month, u.occasion.day).monthName(LocaleController.isRTL)}"
            val whenText = when (u.inDays) {
                0 -> LocaleController.getString(R.string.InuOccasionToday)
                1 -> LocaleController.getString(R.string.InuOccasionTomorrow)
                else -> LocaleController.formatString(R.string.InuOccasionInDays, u.inDays)
            }
            items.add(UItem.asButton(id++, name, "$hijri · ${u.day}/${u.month} · $whenText"))
        }
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuOccasionsInfo)))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {}
}
