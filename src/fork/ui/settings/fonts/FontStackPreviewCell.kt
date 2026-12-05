package desu.inugram.ui.settings.fonts

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import desu.inugram.helpers.font.FontHelper
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper

// entiny: the preview is a small card: a headline, a latin line, two chat bubbles, the three weights, both digit sets and a code line, all in the chosen stack
@SuppressLint("ViewConstructor")
class FontStackPreviewCell(context: Context, private val fragment: BaseFragment) : FrameLayout(context) {
    private var primary: String? = null
    private var fallbacks: List<String> = emptyList()
    private var monoToken: String = ""

    private val card = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val label = text(11f)
    private val headline = text(24f)
    private val latin = text(15f)
    private val incoming = text(15f)
    private val outgoing = text(15f)
    private val regular = text(14f)
    private val bold = text(14f)
    private val italic = text(14f)
    private val digits = text(15f)
    private val code = text(13f)

    init {
        setPadding(AndroidUtilities.dp(14f), AndroidUtilities.dp(10f), AndroidUtilities.dp(14f), AndroidUtilities.dp(10f))
        card.setPadding(AndroidUtilities.dp(16f), AndroidUtilities.dp(14f), AndroidUtilities.dp(16f), AndroidUtilities.dp(16f))
        addView(card, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT.toFloat()))
        label.isAllCaps = true
        label.letterSpacing = 0.08f
        card.addView(label, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
        card.addView(headline, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 6f, 0f, 0f))
        card.addView(latin, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 2f, 0f, 0f))
        card.addView(bubbleRow(incoming, Gravity.START), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 14f, 0f, 0f))
        card.addView(bubbleRow(outgoing, Gravity.END), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 6f, 0f, 0f))
        val weights = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        for (chip in listOf(regular, bold, italic)) {
            chip.gravity = Gravity.CENTER
            chip.setPadding(AndroidUtilities.dp(12f), AndroidUtilities.dp(6f), AndroidUtilities.dp(12f), AndroidUtilities.dp(6f))
            weights.addView(chip, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f, 3, 0, 3, 0))
        }
        card.addView(weights, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 14f, 0f, 0f))
        card.addView(digits, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 12f, 0f, 0f))
        code.setPadding(AndroidUtilities.dp(10f), AndroidUtilities.dp(8f), AndroidUtilities.dp(10f), AndroidUtilities.dp(8f))
        code.textDirection = TEXT_DIRECTION_LTR
        card.addView(code, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0f, 10f, 0f, 0f))
    }

    private fun text(size: Float) = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, size)
        includeFontPadding = false
        setLineSpacing(AndroidUtilities.dp(2f).toFloat(), 1f)
    }

    private fun bubbleRow(bubble: TextView, gravity: Int) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        this.gravity = gravity
        bubble.setPadding(AndroidUtilities.dp(12f), AndroidUtilities.dp(8f), AndroidUtilities.dp(12f), AndroidUtilities.dp(8f))
        bubble.maxWidth = AndroidUtilities.dp(260f)
        bubble.ellipsize = TextUtils.TruncateAt.END
        addView(bubble, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT))
    }

    fun setStack(primary: String?, fallbacks: List<String>, monoToken: String) {
        this.primary = primary
        this.fallbacks = fallbacks
        this.monoToken = monoToken
        refresh()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        refresh()
    }

    private fun color(key: Int) = Theme.getColor(key, fragment.resourceProvider)

    private fun rounded(fill: Int, radius: Float, stroke: Int = 0) = GradientDrawable().apply {
        cornerRadius = AndroidUtilities.dp(radius).toFloat()
        setColor(fill)
        if (stroke != 0) setStroke(AndroidUtilities.dp(1f), stroke)
    }

    private fun refresh() {
        val tfs = resolveTypefaces()
        val textColor = color(Theme.key_windowBackgroundWhiteBlackText)
        val gray = color(Theme.key_windowBackgroundWhiteGrayText)
        val background = color(Theme.key_windowBackgroundWhite)
        val accent = color(Theme.key_featuredStickers_addButton)
        card.background = rounded(ColorUtils.blendARGB(background, textColor, 0.04f), 18f, ColorUtils.blendARGB(background, textColor, 0.08f))

        label.typeface = tfs.bold
        label.setTextColor(accent)
        label.text = LocaleController.getString(R.string.InuFontPreviewTitle)

        headline.typeface = tfs.bold
        headline.setTextColor(textColor)
        headline.text = LocaleController.getString(R.string.InuFontPreviewHeadline)

        latin.typeface = tfs.regular
        latin.setTextColor(gray)
        latin.text = "The quick brown fox jumps over the lazy dog"

        incoming.typeface = tfs.regular
        incoming.setTextColor(color(Theme.key_chat_messageTextIn))
        incoming.background = rounded(color(Theme.key_chat_inBubble), 16f, ColorUtils.blendARGB(background, textColor, 0.06f))
        incoming.text = LocaleController.getString(R.string.InuFontPreviewIn)

        outgoing.typeface = tfs.regular
        outgoing.setTextColor(color(Theme.key_chat_messageTextOut))
        outgoing.background = rounded(color(Theme.key_chat_outBubble), 16f)
        outgoing.text = LocaleController.getString(R.string.InuFontPreviewOut)

        val chipFill = ColorUtils.blendARGB(background, accent, 0.10f)
        regular.typeface = tfs.regular
        regular.text = LocaleController.getString(R.string.InuFontWeightRegular)
        bold.typeface = tfs.bold
        bold.text = LocaleController.getString(R.string.InuFontWeightBold)
        italic.typeface = tfs.italic
        italic.text = LocaleController.getString(R.string.InuFontWeightItalic)
        for (chip in listOf(regular, bold, italic)) {
            chip.setTextColor(textColor)
            chip.background = rounded(chipFill, 14f)
        }

        digits.typeface = tfs.regular
        digits.setTextColor(textColor)
        digits.text = "0123456789  ·  ٠١٢٣٤٥٦٧٨٩"

        code.typeface = tfs.mono ?: Typeface.MONOSPACE
        code.setTextColor(textColor)
        code.background = rounded(ColorUtils.blendARGB(background, textColor, 0.07f), 10f)
        code.text = "val hello = \"مرحباً\"  // mono"
    }

    private fun resolveTypefaces(): FontHelper.PreviewTypefaces {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return FontHelper.buildPreviewTypefaces(primary, fallbacks, monoToken)
        }
        val d = FontHelper.stockDefault
        return FontHelper.PreviewTypefaces(d, d, d, FontHelper.stockMonospace)
    }
}
