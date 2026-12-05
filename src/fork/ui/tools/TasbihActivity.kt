package desu.inugram.ui.tools

import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import desu.inugram.InuConfig
import desu.inugram.helpers.prayer.PrayerHelper
import desu.inugram.ui.settings.SettingsPageActivity
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

// entiny: a tap counter; the tasbih of al-zahra follows the order of the chosen madhab
class TasbihActivity : SettingsPageActivity() {
    private class Step(val text: String, val target: Int)

    private val free = listOf("سُبْحَانَ اللَّهِ", "الْحَمْدُ لِلَّهِ", "اللَّهُ أَكْبَرُ", "لَا إِلَٰهَ إِلَّا اللَّهُ", "أَسْتَغْفِرُ اللَّهَ", "اللَّهُمَّ صَلِّ عَلَىٰ مُحَمَّدٍ وَآلِ مُحَمَّدٍ")

    private fun zahra(): List<Step> = if (InuConfig.PRAYER_MADHAB.value == PrayerHelper.MADHAB_JAFARI) {
        listOf(Step("اللَّهُ أَكْبَرُ", 34), Step("الْحَمْدُ لِلَّهِ", 33), Step("سُبْحَانَ اللَّهِ", 33))
    } else {
        listOf(Step("سُبْحَانَ اللَّهِ", 33), Step("الْحَمْدُ لِلَّهِ", 33), Step("اللَّهُ أَكْبَرُ", 33), Step("لَا إِلَٰهَ إِلَّا اللَّهُ وَحْدَهُ لَا شَرِيكَ لَهُ", 1))
    }

    private var sequence: List<Step> = zahra()
    private var stepIndex = 0
    private var count = 0
    private var total = 0
    private var counterView: LinearLayout? = null
    private var labelView: TextView? = null
    private var countView: TextView? = null
    private var progressView: TextView? = null

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuTasbih)

    private fun counter(): LinearLayout? {
        counterView?.let { return it }
        val ctx = context ?: return null
        val text = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourceProvider)
        val gray = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2, resourceProvider)
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(0, AndroidUtilities.dp(32f), 0, AndroidUtilities.dp(32f))
            labelView = TextView(ctx).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24f)
                setTextColor(text)
                gravity = Gravity.CENTER
            }.also { addView(it) }
            countView = TextView(ctx).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 72f)
                setTextColor(text)
                gravity = Gravity.CENTER
            }.also { addView(it) }
            progressView = TextView(ctx).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
                setTextColor(gray)
                gravity = Gravity.CENTER
            }.also { addView(it) }
            counterView = this
            render()
        }
    }

    private fun render() {
        val step = sequence.getOrNull(stepIndex)
        labelView?.text = step?.text ?: LocaleController.getString(R.string.InuTasbihDone)
        countView?.text = count.toString()
        progressView?.text = if (step != null && step.target > 0) "${count} / ${step.target} · ${LocaleController.formatString(R.string.InuTasbihTotal, total)}"
        else LocaleController.formatString(R.string.InuTasbihTotal, total)
    }

    private fun tap(view: View) {
        val step = sequence.getOrNull(stepIndex) ?: return
        count++
        total++
        if (step.target > 0 && count >= step.target) {
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            stepIndex++
            count = 0
        } else {
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
        render()
    }

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        counter()?.let { items.add(UItem.asCustom(ROW_COUNTER, it)) }
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuTasbihInfo)))
        items.add(UItem.asButton(ROW_ZAHRA, LocaleController.getString(R.string.InuTasbihZahra)))
        free.forEachIndexed { i, t -> items.add(UItem.asButton(ROW_FREE + i, t)) }
        items.add(UItem.asButton(ROW_RESET, LocaleController.getString(R.string.InuAdhkarReset)))
        items.add(UItem.asShadow(null))
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when {
            item.id == ROW_COUNTER -> tap(view)
            item.id == ROW_ZAHRA -> { sequence = zahra(); stepIndex = 0; count = 0; total = 0; render() }
            item.id == ROW_RESET -> { stepIndex = 0; count = 0; total = 0; render() }
            item.id >= ROW_FREE -> {
                sequence = listOf(Step(free[item.id - ROW_FREE], 0))
                stepIndex = 0; count = 0; total = 0; render()
            }
        }
    }

    companion object {
        private const val ROW_COUNTER = 32000
        private const val ROW_ZAHRA = 32001
        private const val ROW_RESET = 32002
        private const val ROW_FREE = 32010
    }
}
