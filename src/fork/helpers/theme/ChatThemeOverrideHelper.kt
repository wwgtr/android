package desu.inugram.helpers.theme

import androidx.core.content.edit
import desu.inugram.InuConfig
import desu.inugram.helpers.InuPrefs

// entiny: the override names a theme the user already has, so nothing is stored but the name
object ChatThemeOverrideHelper {
    private val prefs by lazy {
        InuPrefs.of("inugram_chat_theme")
    }

    @Volatile
    private var cache: Map<Long, String>? = null

    @JvmStatic
    fun isEnabled(): Boolean = InuConfig.PER_CHAT_THEME.value

    @JvmStatic
    fun themeFor(dialogId: Long): String? {
        if (!isEnabled()) return null
        return all()[dialogId]
    }

    @JvmStatic
    fun hasOverride(dialogId: Long): Boolean = themeFor(dialogId) != null

    fun all(): Map<Long, String> {
        cache?.let { return it }
        val map = HashMap<Long, String>()
        for ((key, value) in prefs.all) {
            if (!key.startsWith(PREFIX)) continue
            val id = key.removePrefix(PREFIX).toLongOrNull() ?: continue
            val name = value as? String ?: continue
            if (name.isNotEmpty()) map[id] = name
        }
        cache = map
        return map
    }

    fun set(dialogId: Long, themeName: String?) {
        prefs.edit {
            if (themeName.isNullOrEmpty()) remove(PREFIX + dialogId) else putString(PREFIX + dialogId, themeName)
        }
        cache = null
    }

    @JvmStatic
    fun clearAll() {
        prefs.edit { clear() }
        cache = null
    }

    @JvmStatic
    fun count(): Int = all().size

    private const val PREFIX = "theme_"
}
