package desu.inugram.helpers.pillstack.pills

import android.annotation.SuppressLint
import android.content.Context
import desu.inugram.helpers.pillstack.PillType
import desu.inugram.helpers.prayer.PrayerHelper
import desu.inugram.helpers.prayer.PrayerQuietHelper
import desu.inugram.ui.settings.PrayerSettingsActivity
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.Theme

@SuppressLint("ViewConstructor")
class PrayerPill(context: Context, resourcesProvider: Theme.ResourcesProvider?) : BasePill(context, resourcesProvider) {

    init {
        setupPill(R.drawable.msg_autodelete)
        onUpdateData(false)
    }

    override fun getPillId(): Int = PillType.PRAYER.id

    override fun getRefreshInterval(): Long = 60_000L

    override fun onUpdateData(force: Boolean) {
        textView.setText(label(), force)
        markDataUpdated()
    }

    // entiny: the quiet window wins, it is the state the user most needs to see at a glance
    private fun label(): String {
        if (!PrayerHelper.isEnabled()) return LocaleController.getString(R.string.InuPrayerLocationNotSet)
        if (PrayerQuietHelper.isQuietNow()) {
            return LocaleController.formatString(R.string.InuPrayerQuietLeft, PrayerQuietHelper.minutesLeft())
        }
        val next = PrayerHelper.nextUpcoming() ?: return "--:--"
        val left = ((next.atMillis - System.currentTimeMillis()) / 60_000L).toInt()
        val name = LocaleController.getString(PrayerHelper.titleRes(next.slot))
        if (left <= 0) return name
        if (left < 60) return LocaleController.formatString(R.string.InuPrayerPillMinutes, name, left)
        return LocaleController.formatString(R.string.InuPrayerPillHours, name, left / 60, left % 60)
    }

    override fun onPillClicked() {
        onUpdateData(true)
    }

    override fun onPillLongClicked(): Boolean = showPillMenu {
        addSettingsEntry()
    }

    override fun updateColors() = applyPillColors()

    companion object {
        @JvmStatic
        fun settingsPage(): PrayerSettingsActivity = PrayerSettingsActivity()
    }
}
