package desu.inugram.helpers.tools

import desu.inugram.InuConfig
import desu.inugram.helpers.InuPrefs
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import java.util.Calendar

// entiny: jafari hijri occasions are checked once a day when the app opens
object IslamicReminders {
    private val prefs by lazy { InuPrefs.of("inugram_islamic") }

    private fun today(): String {
        val c = Calendar.getInstance()
        return "${c.get(Calendar.YEAR)}-${c.get(Calendar.DAY_OF_YEAR)}"
    }

    private fun once(tag: String): Boolean {
        val key = "${tag}_${today()}"
        if (prefs.getBoolean(key, false)) return false
        prefs.edit().putBoolean(key, true).apply()
        return true
    }

    fun onResume() {
        if (!InuConfig.OCCASIONS_NOTIFY.value || !once("occasions")) return
        val soon = IslamicData.upcoming(InuConfig.PRAYER_MADHAB.value, InuConfig.HIJRI_ADJUST.value, 2)
        for (u in soon) {
            val name = if (LocaleController.isRTL) u.occasion.ar else u.occasion.en
            val text = LocaleController.getString(if (u.inDays == 0) R.string.InuOccasionToday else R.string.InuOccasionTomorrow)
            ToolsNotifier.post(ToolsNotifier.CHANNEL_ISLAMIC, R.string.InuIslamicChannel, "occasion_${u.occasion.month}_${u.occasion.day}", name, text)
        }
    }
}
