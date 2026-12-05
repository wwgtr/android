package desu.inugram.ui.tools

import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.TextView
import desu.inugram.helpers.tools.IslamicData
import desu.inugram.helpers.tools.IslamicReminders
import desu.inugram.ui.settings.SettingsPageActivity
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

// entiny: tap a dhikr to count it down; finished ones fade so the next one is easy to find
class AdhkarActivity(private val evening: Boolean = false) : SettingsPageActivity() {
    private val remaining = HashMap<Int, Int>()
    private val views = HashMap<Int, TextView>()

    private val list get() = if (evening) IslamicData.EVENING else IslamicData.MORNING

    override fun getTitle(): CharSequence =
        LocaleController.getString(if (evening) R.string.InuAdhkarEvening else R.string.InuAdhkarMorning)

    private fun cell(index: Int, dhikr: IslamicData.Dhikr): TextView? {
        val ctx = context ?: return null
        return views.getOrPut(index) {
            TextView(ctx).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18f)
                setLineSpacing(AndroidUtilities.dp(4f).toFloat(), 1f)
                setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourceProvider))
                gravity = Gravity.START
                textDirection = View.TEXT_DIRECTION_RTL
                setPadding(AndroidUtilities.dp(21f), AndroidUtilities.dp(14f), AndroidUtilities.dp(21f), AndroidUtilities.dp(14f))
            }
        }.also { bind(it, index, dhikr) }
    }

    private fun bind(view: TextView, index: Int, dhikr: IslamicData.Dhikr) {
        val left = remaining[index] ?: dhikr.count
        val meta = buildString {
            append("×").append(left)
            if (dhikr.source.isNotEmpty()) append(" · ").append(dhikr.source)
        }
        view.text = "${dhikr.text}\n\n$meta"
        view.alpha = if (left == 0) 0.4f else 1f
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        val (verse, source) = IslamicReminders.verseOfToday()
        items.add(UItem.asHeader(LocaleController.getString(R.string.InuDailyVerse)))
        items.add(UItem.asShadow("$verse\n— $source"))
        list.forEachIndexed { index, dhikr ->
            val view = cell(index, dhikr) ?: return@forEachIndexed
            items.add(UItem.asCustom(ROW_BASE + index, view))
            items.add(UItem.asShadow(null))
        }
        items.add(UItem.asButton(ROW_RESET, LocaleController.getString(R.string.InuAdhkarReset)))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        if (item.id == ROW_RESET) {
            remaining.clear()
            listView?.adapter?.update(true)
            return
        }
        val index = item.id - ROW_BASE
        val dhikr = list.getOrNull(index) ?: return
        val left = (remaining[index] ?: dhikr.count) - 1
        if (left < 0) return
        remaining[index] = left
        AndroidUtilities.vibrateCursor(view)
        views[index]?.let { bind(it, index, dhikr) }
    }

    companion object {
        private const val ROW_BASE = 31000
        private const val ROW_RESET = 30999
    }
}
