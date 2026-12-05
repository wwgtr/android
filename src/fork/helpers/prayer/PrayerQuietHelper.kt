package desu.inugram.helpers.prayer

import desu.inugram.InuConfig
import desu.inugram.helpers.prayer.PrayerTimes.Slot

// entiny: a time window, not a stored flag, so a missed alarm or a reboot cannot leave the app stuck quiet
object PrayerQuietHelper {

    @JvmStatic
    fun isEnabled(): Boolean = InuConfig.PRAYER_QUIET.value && PrayerHelper.isEnabled()

    @JvmStatic
    fun isQuietNow(now: Long = System.currentTimeMillis()): Boolean {
        if (!isEnabled()) return false
        return currentWindow(now) != null
    }

    @JvmStatic
    fun currentWindow(now: Long = System.currentTimeMillis()): Slot? {
        val minutes = InuConfig.PRAYER_QUIET_MINUTES.value.coerceIn(5, 120)
        val span = minutes * 60_000L
        for (shift in -1..0) {
            val times = PrayerHelper.timesOn(shift) ?: return null
            for (slot in PrayerHelper.NOTIFIABLE) {
                if (slot == Slot.SUNRISE) continue
                if (!PrayerHelper.notifies(slot)) continue
                val at = PrayerHelper.epochOf(shift, slot, times) ?: continue
                if (now in at..(at + span)) return slot
            }
        }
        return null
    }

    // entiny: ghost mode already owns every suppression path, so quiet hours ride it instead of a second one
    @JvmStatic
    fun suppressesPresence(): Boolean = isQuietNow() && InuConfig.PRAYER_QUIET_GHOST.value

    @JvmStatic
    fun suppressesNotifications(): Boolean = isQuietNow() && InuConfig.PRAYER_QUIET_MUTE.value

    @JvmStatic
    fun minutesLeft(now: Long = System.currentTimeMillis()): Int {
        val slot = currentWindow(now) ?: return 0
        val span = InuConfig.PRAYER_QUIET_MINUTES.value.coerceIn(5, 120) * 60_000L
        for (shift in -1..0) {
            val times = PrayerHelper.timesOn(shift) ?: continue
            val at = PrayerHelper.epochOf(shift, slot, times) ?: continue
            if (now in at..(at + span)) return (((at + span) - now) / 60_000L).toInt() + 1
        }
        return 0
    }
}
