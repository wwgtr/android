package desu.inugram.ui.settings

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.SweepGradient
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import desu.inugram.InuConfig
import desu.inugram.helpers.chat.DiacriticColor
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper

// entiny: inline color picker for the diacritic tint — palette plus a hue bar, with a live preview of a vowelled word
@SuppressLint("ViewConstructor")
class HarakatColorCell(
    context: Context,
    private val onChanged: () -> Unit,
) : LinearLayout(context) {

    private val preview = TextView(context)
    private val colorRow = LinearLayout(context)
    private val hueBar = HueBar(context)
    private var customOpen = false

    init {
        orientation = VERTICAL
        setPadding(AndroidUtilities.dp(21f), AndroidUtilities.dp(14f), AndroidUtilities.dp(21f), AndroidUtilities.dp(16f))

        preview.textSize = 22f
        preview.gravity = Gravity.CENTER
        preview.setPadding(0, 0, 0, AndroidUtilities.dp(14f))
        preview.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
        addView(preview, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))

        colorRow.gravity = Gravity.CENTER
        addView(colorRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
        addView(hueBar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 36, 0f, 10f, 0f, 0f))
        rebuild()
    }

    private fun changed() {
        rebuildPreview()
        onChanged()
    }

    private fun rebuildPreview() {
        // entiny: "muhammadun rasulu allah" fully vowelled, so the tint is visible at a glance
        val sample = "مُحَمَّدٌ رَسُولُ اللَّهِ"
        preview.text = DiacriticColor.colorize(forceOn(sample)) ?: sample
    }

    // entiny: the preview must show the tint even while the feature is still off in settings
    private fun forceOn(text: CharSequence): CharSequence {
        val wasOn = InuConfig.HARAKAT_COLORS.value
        if (!wasOn) InuConfig.HARAKAT_COLORS.value = true
        val out = DiacriticColor.colorize(text) ?: text
        if (!wasOn) InuConfig.HARAKAT_COLORS.value = false
        return out
    }

    private fun rebuild() {
        val color = InuConfig.HARAKAT_COLOR.value
        val custom = color != 0 && color !in PALETTE
        hueBar.visibility = if (custom || customOpen) VISIBLE else GONE
        hueBar.setColor(if (color != 0) color else DiacriticColor.color())

        colorRow.removeAllViews()
        for (c in PALETTE) {
            colorRow.addView(ColorCircle(context, c, color == c, false) {
                customOpen = false
                InuConfig.HARAKAT_COLOR.value = c
                rebuild()
                changed()
            }, LinearLayout.LayoutParams(0, AndroidUtilities.dp(42f), 1f))
        }
        colorRow.addView(ColorCircle(context, if (custom) color else 0, custom || customOpen, true) {
            customOpen = true
            if (InuConfig.HARAKAT_COLOR.value in PALETTE) InuConfig.HARAKAT_COLOR.value = Color.HSVToColor(floatArrayOf(0f, 0.75f, 0.9f))
            rebuild()
            changed()
        }, LinearLayout.LayoutParams(0, AndroidUtilities.dp(42f), 1f))
        rebuildPreview()
    }

    private inner class HueBar(context: Context) : View(context) {
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var hue = 0f

        fun setColor(color: Int) {
            if (color == 0) return
            val hsv = FloatArray(3)
            Color.colorToHSV(color, hsv)
            hue = hsv[0]
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            val colors = IntArray(7) { Color.HSVToColor(floatArrayOf(it * 60f, 0.85f, 0.95f)) }
            barPaint.shader = LinearGradient(0f, 0f, w.toFloat(), 0f, colors, null, Shader.TileMode.CLAMP)
        }

        override fun onDraw(canvas: Canvas) {
            val barH = AndroidUtilities.dp(10f).toFloat()
            val top = (height - barH) / 2f
            canvas.drawRoundRect(0f, top, width.toFloat(), top + barH, barH / 2f, barH / 2f, barPaint)
            val x = (hue / 360f) * width
            thumbPaint.color = Color.WHITE
            canvas.drawCircle(x, height / 2f, AndroidUtilities.dp(13f).toFloat(), thumbPaint)
            thumbPaint.color = Color.HSVToColor(floatArrayOf(hue, 0.85f, 0.95f))
            canvas.drawCircle(x, height / 2f, AndroidUtilities.dp(10f).toFloat(), thumbPaint)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) parent.requestDisallowInterceptTouchEvent(true)
            hue = (event.x / width * 360f).coerceIn(0f, 359f)
            InuConfig.HARAKAT_COLOR.value = Color.HSVToColor(floatArrayOf(hue, 0.85f, 0.95f))
            invalidate()
            changed()
            if (event.actionMasked == MotionEvent.ACTION_UP) rebuild()
            return true
        }
    }

    private class ColorCircle(
        context: Context,
        private val colorValue: Int,
        private val checked: Boolean,
        private val rainbow: Boolean,
        onClick: () -> Unit,
    ) : View(context) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = AndroidUtilities.dpf2(2f)
        }

        init {
            setOnClickListener { onClick() }
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            if (rainbow) {
                val colors = IntArray(7) { Color.HSVToColor(floatArrayOf(it * 60f, 0.85f, 0.95f)) }
                fill.shader = SweepGradient(w / 2f, h / 2f, colors, null)
            }
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val outer = minOf(width, height) / 2f - AndroidUtilities.dpf2(1f)
            val base = if (colorValue == 0) 0xFF8E8E93.toInt() else colorValue
            if (!rainbow) fill.color = base
            ring.color = if (rainbow && colorValue == 0) Theme.getColor(Theme.key_windowBackgroundWhiteBlueIcon) else base
            if (checked) {
                canvas.drawCircle(cx, cy, outer, ring)
                canvas.drawCircle(cx, cy, outer - AndroidUtilities.dpf2(4f), fill)
            } else {
                canvas.drawCircle(cx, cy, outer - AndroidUtilities.dpf2(2f), fill)
            }
        }
    }

    companion object {
        val PALETTE = intArrayOf(
            0,
            0xFFE53935.toInt(),
            0xFFEF6C00.toInt(),
            0xFF43A047.toInt(),
            0xFF00897B.toInt(),
            0xFF1E88E5.toInt(),
            0xFF8E24AA.toInt(),
            0xFFD81B60.toInt(),
        )
    }
}
