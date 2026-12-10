package desu.inugram.ui.settings

import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.Components.LayoutHelper

// entiny: the experimental rocket switch is drawn unlike every other row on purpose: a hazard gradient card with its own badge, so it is never mistaken for a normal setting
object RocketButton {
    private const val ON_START = 0xFFFF2D95.toInt()
    private const val ON_END = 0xFFFF7A00.toInt()
    private const val OFF_START = 0xFF3A1C4A.toInt()
    private const val OFF_END = 0xFF4A2A10.toInt()
    private const val HAZARD = 0xFFFFD600.toInt()
    private const val INK = 0xFF111111.toInt()

    fun create(page: SchemaPageActivity): View {
        val ctx = page.context ?: org.telegram.messenger.ApplicationLoader.applicationContext
        val dp = { v: Float -> AndroidUtilities.dp(v) }

        val title = TextView(ctx).apply {
            text = "🚀  " + LocaleController.getString(R.string.InuRocketTitle)
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17f)
            typeface = AndroidUtilities.bold()
        }
        val badge = TextView(ctx).apply {
            text = LocaleController.getString(R.string.InuRocketBadge)
            setTextColor(HAZARD)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11f)
            typeface = AndroidUtilities.bold()
            setPadding(dp(8f), dp(2f), dp(8f), dp(2f))
            background = GradientDrawable().apply { setColor(INK); cornerRadius = dp(8f).toFloat(); setStroke(dp(1f), HAZARD) }
        }
        val head = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(title, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT))
            addView(badge, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 8f, 0f, 8f, 0f))
        }
        val sub = TextView(ctx).apply {
            text = LocaleController.getString(R.string.InuRocketSub)
            setTextColor(0xE6FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            ellipsize = TextUtils.TruncateAt.END
        }
        val texts = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(head)
            addView(sub, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0f, 4f, 0f, 0f))
        }
        val state = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            typeface = AndroidUtilities.bold()
            gravity = Gravity.CENTER
            setPadding(dp(12f), dp(6f), dp(12f), dp(6f))
        }
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(state, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 12f, 0f, 0f, 0f))
            isClickable = true
            isFocusable = true
        }

        fun render() {
            val on = InuConfig.ROCKET_DOWNLOADS.value
            card.background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                if (on) intArrayOf(ON_START, ON_END) else intArrayOf(OFF_START, OFF_END),
            ).apply {
                cornerRadius = dp(16f).toFloat()
                setStroke(dp(2f), HAZARD)
            }
            state.text = LocaleController.getString(if (on) R.string.InuRocketOn else R.string.InuRocketOff)
            state.setTextColor(if (on) ON_START else OFF_START)
            state.background = GradientDrawable().apply { setColor(if (on) 0xFFFFFFFF.toInt() else HAZARD); cornerRadius = dp(14f).toFloat() }
            card.contentDescription = title.text.toString() + ", " + state.text
        }

        card.setOnClickListener {
            if (InuConfig.ROCKET_DOWNLOADS.value) {
                InuConfig.ROCKET_DOWNLOADS.value = false
                render()
                return@setOnClickListener
            }
            val activity = page.parentActivity ?: return@setOnClickListener
            AlertDialog.Builder(activity, page.resourceProvider)
                .setTitle("🚀  " + LocaleController.getString(R.string.InuRocketTitle))
                .setMessage(LocaleController.getString(R.string.InuRocketWarn))
                .setPositiveButton(LocaleController.getString(R.string.InuRocketEnable)) { _, _ ->
                    InuConfig.ROCKET_DOWNLOADS.value = true
                    render()
                }
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                .show()
        }
        render()

        return FrameLayout(ctx).apply {
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            addView(card, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT.toFloat()))
        }
    }
}
