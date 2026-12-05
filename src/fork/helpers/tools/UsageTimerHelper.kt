package desu.inugram.helpers.tools

import desu.inugram.InuConfig
import desu.inugram.helpers.InuPrefs
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import java.util.Calendar

// entiny: counts foreground time per local day and nudges once when the daily limit is passed
object UsageTimerHelper {
    private val prefs by lazy { InuPrefs.of("inugram_usage") }
    private var resumedAt = 0L
    private val tick = Runnable { check() }

    private fun dayKey(): String {
        val c = Calendar.getInstance()
        return "${c.get(Calendar.YEAR)}-${c.get(Calendar.DAY_OF_YEAR)}"
    }

    fun todayMillis(): Long {
        val stored = prefs.getLong("ms_" + dayKey(), 0L)
        return stored + if (resumedAt > 0) System.currentTimeMillis() - resumedAt else 0L
    }

    fun todayLabel(): String {
        val minutes = todayMillis() / 60_000L
        return LocaleController.formatString(R.string.InuUsageToday, minutes / 60, minutes % 60)
    }

    fun onResume() {
        resumedAt = System.currentTimeMillis()
        AndroidUtilities.cancelRunOnUIThread(tick)
        if (InuConfig.USAGE_LIMIT.value) AndroidUtilities.runOnUIThread(tick, 60_000L)
    }

    fun onPause() {
        AndroidUtilities.cancelRunOnUIThread(tick)
        if (resumedAt == 0L) return
        val key = "ms_" + dayKey()
        prefs.edit().putLong(key, prefs.getLong(key, 0L) + System.currentTimeMillis() - resumedAt).apply()
        resumedAt = 0L
    }

    private fun check() {
        if (!InuConfig.USAGE_LIMIT.value) return
        val limit = InuConfig.USAGE_LIMIT_MINUTES.value.coerceAtLeast(5) * 60_000L
        val notifiedKey = "notified_" + dayKey()
        if (todayMillis() >= limit && !prefs.getBoolean(notifiedKey, false)) {
            prefs.edit().putBoolean(notifiedKey, true).apply()
            ToolsNotifier.post(
                ToolsNotifier.CHANNEL_TOOLS, R.string.InuToolsChannel, "usage",
                LocaleController.getString(R.string.InuUsageLimit),
                LocaleController.formatString(R.string.InuUsageLimitReached, InuConfig.USAGE_LIMIT_MINUTES.value),
            )
        }
        AndroidUtilities.runOnUIThread(tick, 60_000L)
    }
}
