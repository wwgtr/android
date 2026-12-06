package desu.inugram.ui.settings

import android.view.View
import androidx.core.content.edit
import desu.inugram.InuConfig
import desu.inugram.helpers.InuUtils
import desu.inugram.helpers.theme.GlassGlareHelper
import desu.inugram.helpers.theme.LiquidGlassTuning
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.Components.UItem
import org.telegram.ui.Components.UniversalAdapter

// entiny: one page for the whole liquid glass look: the master switch and every lens control, with a live glass preview
class LiquidGlassActivity : SettingsPageActivity() {
    private val sliders = LinkedHashMap<InuConfig.IntItem, SliderCell>()
    private var preview: GlassPreviewCell? = null

    override fun getTitle(): CharSequence = LocaleController.getString(R.string.InuLiquidGlassPage)

    override fun fillItems(items: ArrayList<UItem>, adapter: UniversalAdapter?) {
        val context = context ?: return
        items.add(mkTwoLineCheckItem(TOGGLE_ALL, R.string.InuLiquidGlassPage, R.string.InuLiquidGlassAllInfo, InuConfig.LIQUID_GLASS_ALL.value))
        if (!LiquidGlassTuning.supported()) {
            items.add(UItem.asShadow(LocaleController.getString(R.string.InuLiquidGlassUnsupported)))
        } else {
            items.add(UItem.asShadow(null))
        }

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuLiquidGlassPreview)))
        if (preview?.context !== context) {
            preview = GlassPreviewCell(context, getResourceProvider())
            sliders.clear()
        }
        items.add(UItem.asCustom(preview))
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuLiquidGlassLens)))
        slider(items, SLIDER_THICKNESS, R.string.InuLiquidGlassThickness, InuConfig.LIQUID_GLASS_THICKNESS, 25..300)
        slider(items, SLIDER_INTENSITY, R.string.InuLiquidGlassIntensity, InuConfig.LIQUID_GLASS_INTENSITY, 0..150)
        slider(items, SLIDER_REFRACTION, R.string.InuLiquidGlassRefraction, InuConfig.LIQUID_GLASS_REFRACTION, 0..300)
        slider(items, SLIDER_ANGLE, R.string.InuLiquidGlassAngle, InuConfig.LIQUID_GLASS_ANGLE, 0..360, "°")
        slider(items, SLIDER_CHROMA, R.string.InuLiquidGlassChroma, InuConfig.LIQUID_GLASS_CHROMA, 0..100)
        items.add(UItem.asShadow(null))

        items.add(UItem.asHeader(LocaleController.getString(R.string.InuLiquidGlassSurface)))
        slider(items, SLIDER_VIBRANCY, R.string.InuLiquidGlassVibrancy, InuConfig.LIQUID_GLASS_VIBRANCY, 50..250)
        slider(items, SLIDER_TINT, R.string.InuLiquidGlassTint, InuConfig.LIQUID_GLASS_TINT, 0..100)
        slider(items, SLIDER_BLUR, R.string.InuLiquidGlassBlur, InuConfig.LIQUID_GLASS_BLUR, 10..200)
        slider(items, SLIDER_SMOOTH, R.string.InuLiquidGlassSmooth, InuConfig.LIQUID_GLASS_SMOOTH, 0..100)
        items.add(mkTwoLineCheckItem(TOGGLE_GLARE, R.string.InuGlassGlare, R.string.InuLiquidGlassGlareInfo, !InuConfig.DISABLE_GLASS_GLARE.value))
        items.add(UItem.asShadow(null))

        items.add(UItem.asButton(BUTTON_MORE, R.drawable.entiny_ios_settings, LocaleController.getString(R.string.InuIosSettings)))
        items.add(UItem.asButton(BUTTON_RESET, LocaleController.getString(R.string.InuLiquidGlassReset)))
        items.add(UItem.asShadow(LocaleController.getString(R.string.InuLiquidGlassFooter)))
    }

    private fun slider(items: ArrayList<UItem>, id: Int, title: Int, setting: InuConfig.IntItem, range: IntRange, unit: String = "%") {
        val context = context ?: return
        val cell = sliders.getOrPut(setting) {
            var changed = false
            SliderCell(
                context, min = range.first.toFloat(), max = range.last.toFloat(),
                defaultValue = setting.default.toFloat(),
                initialValue = setting.value.coerceIn(range).toFloat(),
                step = 1f,
                title = LocaleController.getString(title),
                format = { "${it.toInt()}$unit" },
                onChanged = {
                    setting.value = it.toInt()
                    changed = true
                    preview?.refreshGlass()
                },
                onReleased = {
                    if (changed) {
                        changed = false
                        refresh()
                        if (setting === InuConfig.LIQUID_GLASS_BLUR) showRestartBulletin()
                    }
                },
            )
        }
        cell.updateColors()
        items.add(UItem.asCustom(id, cell))
    }

    private fun refresh() {
        GlassGlareHelper.invalidateLiquidGlass()
        preview?.refreshGlass()
    }

    override fun onClick(item: UItem, view: View, position: Int, x: Float, y: Float) {
        when (item.id) {
            TOGGLE_ALL -> {
                val on = !InuConfig.LIQUID_GLASS_ALL.value
                LiquidGlassTuning.setAll(on)
                for ((setting, cell) in sliders) cell.updateValue(setting.value.toFloat())
                refresh()
                listView.adapter.update(true)
                showRestartBulletin()
            }

            TOGGLE_GLARE -> {
                InuConfig.DISABLE_GLASS_GLARE.value = !InuConfig.DISABLE_GLASS_GLARE.value
                refresh()
                listView.adapter.update(true)
            }

            BUTTON_MORE -> presentFragment(IosStyleSettingsActivity())

            BUTTON_RESET -> {
                val blurChanged = InuConfig.LIQUID_GLASS_BLUR.value != InuConfig.LIQUID_GLASS_BLUR.default
                InuConfig.prefs.edit {
                    for (setting in sliders.keys) setting.unsafeSet(setting.default, this)
                }
                for ((setting, cell) in sliders) cell.updateValue(setting.default.toFloat())
                refresh()
                if (blurChanged) showRestartBulletin()
            }
        }
    }

    companion object {
        private val TOGGLE_ALL = InuUtils.generateId()
        private val TOGGLE_GLARE = InuUtils.generateId()
        private val BUTTON_MORE = InuUtils.generateId()
        private val BUTTON_RESET = InuUtils.generateId()
        private val SLIDER_THICKNESS = InuUtils.generateId()
        private val SLIDER_INTENSITY = InuUtils.generateId()
        private val SLIDER_REFRACTION = InuUtils.generateId()
        private val SLIDER_ANGLE = InuUtils.generateId()
        private val SLIDER_CHROMA = InuUtils.generateId()
        private val SLIDER_VIBRANCY = InuUtils.generateId()
        private val SLIDER_TINT = InuUtils.generateId()
        private val SLIDER_BLUR = InuUtils.generateId()
        private val SLIDER_SMOOTH = InuUtils.generateId()
    }
}
