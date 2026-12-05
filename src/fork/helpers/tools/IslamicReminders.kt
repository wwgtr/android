package desu.inugram.helpers.tools

import desu.inugram.InuConfig
import desu.inugram.helpers.InuPrefs
import desu.inugram.helpers.prayer.PrayerTimes.Slot
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import java.util.Calendar

// entiny: adhkar ride on the fajr and asr alarms; the verse and occasions are checked once a day when the app opens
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

    fun verseOfToday(): Pair<String, String> {
        val c = Calendar.getInstance()
        val index = (c.get(Calendar.YEAR) * 366 + c.get(Calendar.DAY_OF_YEAR)) % IslamicData.VERSES.size
        return IslamicData.VERSES[index]
    }

    @JvmStatic
    fun onPrayer(slot: Slot) {
        when (slot) {
            Slot.FAJR -> {
                if (InuConfig.ADHKAR_REMINDER.value && once("morning")) {
                    ToolsNotifier.post(
                        ToolsNotifier.CHANNEL_ISLAMIC, R.string.InuIslamicChannel, "adhkar_morning",
                        LocaleController.getString(R.string.InuAdhkarMorning), LocaleController.getString(R.string.InuAdhkarReminderText),
                    )
                }
                postVerse()
            }
            Slot.ASR -> if (InuConfig.ADHKAR_REMINDER.value && once("evening")) {
                ToolsNotifier.post(
                    ToolsNotifier.CHANNEL_ISLAMIC, R.string.InuIslamicChannel, "adhkar_evening",
                    LocaleController.getString(R.string.InuAdhkarEvening), LocaleController.getString(R.string.InuAdhkarReminderText),
                )
            }
            Slot.MAGHRIB -> if (InuConfig.DUAS_REMIND.value && Calendar.getInstance().get(Calendar.DAY_OF_WEEK) == Calendar.THURSDAY && once("kumayl")) {
                ToolsNotifier.post(ToolsNotifier.CHANNEL_ISLAMIC, R.string.InuIslamicChannel, "duas_thursday", LocaleController.getString(R.string.InuDuas), LocaleController.getString(R.string.InuDuasThursday))
            }
            Slot.ISHA -> {
                val target = desu.inugram.helpers.islamic.QuranPlayer.wirdTarget
                if (target > 0 && desu.inugram.helpers.islamic.QuranPlayer.wirdToday < target && once("wird")) {
                    ToolsNotifier.post(ToolsNotifier.CHANNEL_ISLAMIC, R.string.InuIslamicChannel, "wird", LocaleController.getString(R.string.InuQuranWird),
                        LocaleController.formatString(R.string.InuQuranWirdReminder, desu.inugram.helpers.islamic.QuranPlayer.wirdToday, target))
                }
            }
            else -> {}
        }
        if (slot == Slot.FAJR && InuConfig.DUAS_REMIND.value && Calendar.getInstance().get(Calendar.DAY_OF_WEEK) == Calendar.FRIDAY && once("friday")) {
            ToolsNotifier.post(ToolsNotifier.CHANNEL_ISLAMIC, R.string.InuIslamicChannel, "duas_friday", LocaleController.getString(R.string.InuDuas), LocaleController.getString(R.string.InuDuasFriday))
        }
    }

    private fun postVerse() {
        if (!InuConfig.DAILY_VERSE.value || !once("verse")) return
        val (text, source) = verseOfToday()
        ToolsNotifier.post(ToolsNotifier.CHANNEL_ISLAMIC, R.string.InuIslamicChannel, "verse", LocaleController.getString(R.string.InuDailyVerse), "$text\n— $source")
    }

    fun onResume() {
        if (Calendar.getInstance().get(Calendar.HOUR_OF_DAY) >= 6) postVerse()
        if (!InuConfig.OCCASIONS_NOTIFY.value || !once("occasions")) return
        val soon = IslamicData.upcoming(InuConfig.PRAYER_MADHAB.value, InuConfig.HIJRI_ADJUST.value, 2)
        for (u in soon) {
            val name = if (LocaleController.isRTL) u.occasion.ar else u.occasion.en
            val text = LocaleController.getString(if (u.inDays == 0) R.string.InuOccasionToday else R.string.InuOccasionTomorrow)
            ToolsNotifier.post(ToolsNotifier.CHANNEL_ISLAMIC, R.string.InuIslamicChannel, "occasion_${u.occasion.month}_${u.occasion.day}", name, text)
        }
    }
}
