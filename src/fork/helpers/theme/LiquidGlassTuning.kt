package desu.inugram.helpers.theme

import desu.inugram.InuConfig
import org.telegram.messenger.LiteMode

// entiny: the lens knobs of the backdrop library (refraction height and amount, chromatic aberration, vibrancy, smoother corners) mapped onto telegram's own liquid glass shader
object LiquidGlassTuning {
    @JvmStatic
    fun thickness(base: Float): Float = base * InuConfig.LIQUID_GLASS_THICKNESS.value.coerceIn(25, 300) / 100f

    @JvmStatic
    fun index(base: Float): Float = 1f + (base - 1f) * InuConfig.LIQUID_GLASS_REFRACTION.value.coerceIn(0, 300) / 100f

    @JvmStatic
    fun chroma(): Float = InuConfig.LIQUID_GLASS_CHROMA.value.coerceIn(0, 100) / 100f

    @JvmStatic
    fun squircle(): Float = InuConfig.LIQUID_GLASS_SMOOTH.value.coerceIn(0, 100) / 100f

    @JvmStatic
    fun vibrancy(): Float = InuConfig.LIQUID_GLASS_VIBRANCY.value.coerceIn(50, 250) / 100f

    @JvmStatic
    fun version(): Int = listOf(
        InuConfig.LIQUID_GLASS_THICKNESS.value, InuConfig.LIQUID_GLASS_REFRACTION.value, InuConfig.LIQUID_GLASS_CHROMA.value,
        InuConfig.LIQUID_GLASS_SMOOTH.value, InuConfig.LIQUID_GLASS_VIBRANCY.value,
    ).hashCode()

    @JvmStatic
    fun changedSince(seen: Int): Boolean = seen != version()

    fun supported(): Boolean = android.os.Build.VERSION.SDK_INT >= 33

    // entiny: one switch turns on the whole native glass: the lite mode liquid glass and blur flags, the island layout and the glare, with the library's look as the starting values
    fun setAll(on: Boolean) {
        InuConfig.LIQUID_GLASS_ALL.value = on
        LiteMode.toggleFlag(LiteMode.FLAG_LIQUID_GLASS, on)
        if (on) {
            LiteMode.toggleFlag(LiteMode.FLAG_CHAT_BLUR, true)
            InuConfig.M3_BOTTOM_TABS.value = false
            InuConfig.NON_ISLAND_FOLDERS_BAR.value = false
            InuConfig.NON_ISLAND_SHARED_MEDIA_TABS.value = false
            InuConfig.NON_ISLAND_GLOBAL_SEARCH.value = false
            InuConfig.NON_ISLAND_CHAT_ELEMENTS.value = false
            InuConfig.DISABLE_GLASS_GLARE.value = false
            if (InuConfig.LIQUID_GLASS_VIBRANCY.value == InuConfig.LIQUID_GLASS_VIBRANCY.default) InuConfig.LIQUID_GLASS_VIBRANCY.value = 150
            if (InuConfig.LIQUID_GLASS_SMOOTH.value == InuConfig.LIQUID_GLASS_SMOOTH.default) InuConfig.LIQUID_GLASS_SMOOTH.value = 60
            if (InuConfig.LIQUID_GLASS_CHROMA.value == InuConfig.LIQUID_GLASS_CHROMA.default) InuConfig.LIQUID_GLASS_CHROMA.value = 35
        }
        GlassGlareHelper.invalidateLiquidGlass()
    }
}
