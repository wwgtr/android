package desu.inugram.helpers.media

import android.content.Context
import android.graphics.Color
import android.graphics.PointF
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import desu.inugram.helpers.InuPrefs
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.EditTextBoldCursor
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.PhotoFilterView

// entiny: one-tap looks for the photo and video editor, built on telegram's own filter engine (the same adjustments the sliders expose), plus looks the user saves from their current sliders
object PhotoFilterPresets {
    private val prefs by lazy { InuPrefs.of("inugram_filter_presets") }

    private class Preset(val id: String, val nameRes: Int) {
        var enhance = 0f; var exposure = 0f; var contrast = 0f; var warmth = 0f; var saturation = 0f
        var fade = 0f; var highlights = 0f; var shadows = 0f; var vignette = 0f; var grain = 0f
        var sharpen = 0f; var softenSkin = 0f; var tintShadows = 0; var tintHighlights = 0
    }

    private fun preset(id: String, nameRes: Int, block: Preset.() -> Unit) = Preset(id, nameRes).apply(block)

    private val BUILTIN = listOf(
        preset("vivid", R.string.InuFilterVivid) { enhance = 25f; contrast = 14f; saturation = 20f; sharpen = 14f },
        preset("cinematic", R.string.InuFilterCinematic) { contrast = 18f; saturation = -8f; fade = 14f; vignette = 24f; tintShadows = 0x12343d; tintHighlights = 0x3a2c18 },
        preset("bw", R.string.InuFilterBW) { saturation = -100f; contrast = 16f; grain = 10f },
        preset("warm", R.string.InuFilterWarm) { warmth = 34f; exposure = 5f; saturation = 10f },
        preset("cool", R.string.InuFilterCool) { warmth = -28f; saturation = 6f; contrast = 10f },
        preset("vintage", R.string.InuFilterVintage) { fade = 30f; warmth = 20f; saturation = -14f; grain = 20f; vignette = 28f },
        preset("portrait", R.string.InuFilterPortrait) { softenSkin = 40f; exposure = 5f; saturation = 8f; sharpen = 10f },
        preset("food", R.string.InuFilterFood) { saturation = 24f; contrast = 12f; warmth = 10f; sharpen = 18f },
        preset("night", R.string.InuFilterNight) { exposure = 20f; shadows = 30f; sharpen = 10f; grain = 8f },
    )

    private fun stateOf(p: Preset): MediaController.SavedFilterState {
        val s = MediaController.SavedFilterState()
        s.enhanceValue = p.enhance; s.exposureValue = p.exposure; s.contrastValue = p.contrast
        s.warmthValue = p.warmth; s.saturationValue = p.saturation; s.fadeValue = p.fade
        s.highlightsValue = p.highlights; s.shadowsValue = p.shadows; s.vignetteValue = p.vignette
        s.grainValue = p.grain; s.sharpenValue = p.sharpen; s.softenSkinValue = p.softenSkin
        s.tintShadowsColor = p.tintShadows; s.tintHighlightsColor = p.tintHighlights
        s.curvesToolValue = org.telegram.ui.Components.PhotoFilterView.CurvesToolValue()
        s.blurType = 0; s.blurExcludePoint = PointF(0.5f, 0.5f); s.blurExcludeSize = 0.35f
        s.blurExcludeBlurSize = 0.15f; s.blurAngle = (Math.PI / 2.0).toFloat()
        return s
    }

    private val FIELDS = listOf("enhance", "exposure", "contrast", "warmth", "saturation", "fade", "highlights", "shadows", "vignette", "grain", "sharpen", "softenSkin", "tintShadows", "tintHighlights")

    private fun serialize(s: MediaController.SavedFilterState): String = listOf(
        s.enhanceValue, s.exposureValue, s.contrastValue, s.warmthValue, s.saturationValue, s.fadeValue,
        s.highlightsValue, s.shadowsValue, s.vignetteValue, s.grainValue, s.sharpenValue, s.softenSkinValue,
        s.tintShadowsColor.toFloat(), s.tintHighlightsColor.toFloat(),
    ).joinToString(",")

    private fun deserialize(data: String): MediaController.SavedFilterState? {
        val v = data.split(",").mapNotNull { it.toFloatOrNull() }
        if (v.size < FIELDS.size) return null
        val s = MediaController.SavedFilterState()
        s.enhanceValue = v[0]; s.exposureValue = v[1]; s.contrastValue = v[2]; s.warmthValue = v[3]
        s.saturationValue = v[4]; s.fadeValue = v[5]; s.highlightsValue = v[6]; s.shadowsValue = v[7]
        s.vignetteValue = v[8]; s.grainValue = v[9]; s.sharpenValue = v[10]; s.softenSkinValue = v[11]
        s.tintShadowsColor = v[12].toInt(); s.tintHighlightsColor = v[13].toInt()
        s.curvesToolValue = org.telegram.ui.Components.PhotoFilterView.CurvesToolValue()
        s.blurExcludePoint = PointF(0.5f, 0.5f); s.blurExcludeSize = 0.35f; s.blurExcludeBlurSize = 0.15f
        s.blurAngle = (Math.PI / 2.0).toFloat()
        return s
    }

    private fun customNames(): List<String> = prefs.getString("order", "")!!.split("\n").filter { it.isNotEmpty() }

    private fun saveCustom(name: String, s: MediaController.SavedFilterState) {
        val order = customNames().toMutableList()
        order.remove(name)
        order.add(name)
        prefs.edit().putString("order", order.joinToString("\n")).putString("p_$name", serialize(s)).apply()
    }

    private fun deleteCustom(name: String) {
        val order = customNames().toMutableList()
        order.remove(name)
        prefs.edit().putString("order", order.joinToString("\n")).remove("p_$name").apply()
    }

    @JvmStatic
    fun buildStrip(context: Context, view: PhotoFilterView): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(AndroidUtilities.dp(8f), 0, AndroidUtilities.dp(8f), 0)
        }
        val scroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(row, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, 36f))
        }

        fun chip(text: String, highlighted: Boolean, onClick: () -> Unit, onLong: (() -> Unit)? = null): TextView = TextView(context).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            setTextColor(if (highlighted) Color.WHITE else -0x11000001)
            setPadding(AndroidUtilities.dp(14f), 0, AndroidUtilities.dp(14f), 0)
            background = Theme.createRoundRectDrawable(AndroidUtilities.dp(16f), if (highlighted) Theme.getColor(Theme.key_chats_actionBackground) else 0x33ffffff)
            setOnClickListener { onClick() }
            if (onLong != null) setOnLongClickListener { onLong(); true }
        }

        fun rebuild() {
            row.removeAllViews()
            row.addView(chip("＋ " + LocaleController.getString(R.string.InuFilterSave), false, {
                askName(context, view) { rebuild() }
            }), LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 32, Gravity.CENTER_VERTICAL, 0, 0, 6, 0))
            for (name in customNames().asReversed()) {
                row.addView(chip(name, false, {
                    deserialize(prefs.getString("p_$name", "")!!)?.let { view.inu_applyState(it) }
                }, {
                    confirmDelete(context, name) { rebuild() }
                }), LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 32, Gravity.CENTER_VERTICAL, 0, 0, 6, 0))
            }
            for (p in BUILTIN) {
                row.addView(chip(LocaleController.getString(p.nameRes), false, {
                    view.inu_applyState(stateOf(p))
                }), LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 32, Gravity.CENTER_VERTICAL, 0, 0, 6, 0))
            }
        }
        rebuild()
        return scroll
    }

    private fun askName(context: Context, view: PhotoFilterView, done: () -> Unit) {
        val input = EditTextBoldCursor(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            hint = LocaleController.getString(R.string.InuFilterName)
            setPadding(AndroidUtilities.dp(4f), 0, AndroidUtilities.dp(4f), 0)
        }
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(AndroidUtilities.dp(22f), AndroidUtilities.dp(4f), AndroidUtilities.dp(22f), 0)
            addView(input, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT))
        }
        AlertDialog.Builder(context)
            .setTitle(LocaleController.getString(R.string.InuFilterSave))
            .setView(container)
            .setPositiveButton(LocaleController.getString(R.string.Save)) { _, _ ->
                val name = input.text?.toString()?.trim().orEmpty().take(24)
                if (name.isNotEmpty()) {
                    saveCustom(name, view.savedFilterState)
                    done()
                }
            }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
        input.requestFocus()
        AndroidUtilities.showKeyboard(input)
    }

    private fun confirmDelete(context: Context, name: String, done: () -> Unit) {
        AlertDialog.Builder(context)
            .setTitle(name)
            .setMessage(LocaleController.getString(R.string.InuFilterDelete))
            .setPositiveButton(LocaleController.getString(R.string.Delete)) { _, _ -> deleteCustom(name); done() }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }
}
