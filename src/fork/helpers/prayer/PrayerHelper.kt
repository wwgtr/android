package desu.inugram.helpers.prayer

import desu.inugram.InuConfig
import desu.inugram.helpers.prayer.PrayerTimes.Slot
import org.telegram.messenger.LocaleController
import java.util.Calendar
import java.util.TimeZone
import org.telegram.messenger.R

object PrayerHelper {
    val NOTIFIABLE = listOf(Slot.FAJR, Slot.SUNRISE, Slot.DHUHR, Slot.ASR, Slot.MAGHRIB, Slot.ISHA)

    @JvmStatic
    fun isEnabled(): Boolean = InuConfig.PRAYER_TIMES.value && hasLocation()

    @JvmStatic
    fun hasLocation(): Boolean = point() != null

    // entiny: same "lat,lon" shape the weather pill stores, so neither needs a location permission
    fun point(): Pair<Double, Double>? {
        val raw = InuConfig.PRAYER_LOCATION.value
        if (raw.isEmpty()) return null
        val comma = raw.indexOf(',')
        if (comma <= 0) return null
        val latitude = raw.substring(0, comma).toDoubleOrNull() ?: return null
        val longitude = raw.substring(comma + 1).toDoubleOrNull() ?: return null
        return latitude to longitude
    }

    @JvmStatic
    fun setPoint(latitude: Double, longitude: Double, address: String?) {
        InuConfig.PRAYER_LOCATION.value = "$latitude,$longitude"
        InuConfig.PRAYER_LOCATION_ADDRESS.value = address.orEmpty()
        AdhanScheduler.reschedule()
    }

    @JvmStatic
    fun locationLabel(): CharSequence {
        val p = point() ?: return LocaleController.getString(R.string.InuPrayerLocationNotSet)
        val address = InuConfig.PRAYER_LOCATION_ADDRESS.value
        return if (address.isNotEmpty()) address else String.format(java.util.Locale.US, "%.4f, %.4f", p.first, p.second)
    }

    fun method(): PrayerTimes.Method =
        PrayerTimes.Method.entries.getOrElse(InuConfig.PRAYER_METHOD.value) { PrayerTimes.Method.JAFARI }

    fun asr(): PrayerTimes.Asr =
        PrayerTimes.Asr.entries.getOrElse(InuConfig.PRAYER_ASR.value) { PrayerTimes.Asr.STANDARD }

    fun highLats(): PrayerTimes.HighLats =
        PrayerTimes.HighLats.entries.getOrElse(InuConfig.PRAYER_HIGH_LATS.value) { PrayerTimes.HighLats.NIGHT_MIDDLE }

    fun notifies(slot: Slot): Boolean = when (slot) {
        Slot.FAJR -> InuConfig.PRAYER_NOTIFY_FAJR.value
        Slot.SUNRISE -> InuConfig.PRAYER_NOTIFY_SUNRISE.value
        Slot.DHUHR -> InuConfig.PRAYER_NOTIFY_DHUHR.value
        Slot.ASR -> InuConfig.PRAYER_NOTIFY_ASR.value
        Slot.MAGHRIB -> InuConfig.PRAYER_NOTIFY_MAGHRIB.value
        Slot.ISHA -> InuConfig.PRAYER_NOTIFY_ISHA.value
        else -> false
    }

    fun titleRes(slot: Slot): Int = when (slot) {
        Slot.IMSAK -> R.string.InuPrayerImsak
        Slot.FAJR -> R.string.InuPrayerFajr
        Slot.SUNRISE -> R.string.InuPrayerSunrise
        Slot.DHUHR -> R.string.InuPrayerDhuhr
        Slot.ASR -> R.string.InuPrayerAsr
        Slot.SUNSET -> R.string.InuPrayerSunset
        Slot.MAGHRIB -> R.string.InuPrayerMaghrib
        Slot.ISHA -> R.string.InuPrayerIsha
        Slot.MIDNIGHT -> R.string.InuPrayerMidnight
    }

    // entiny: the offset is read for the target day, so a DST switch does not shift the whole table
    private fun offsetHours(atMillis: Long): Double =
        TimeZone.getDefault().getOffset(atMillis) / 3600000.0

    private fun startOfDay(dayShift: Int): Calendar = Calendar.getInstance().apply {
        add(Calendar.DAY_OF_YEAR, dayShift)
        set(Calendar.HOUR_OF_DAY, 12)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }

    fun timesOn(dayShift: Int): PrayerTimes.Times? {
        val p = point() ?: return null
        val noon = startOfDay(dayShift)
        return PrayerTimes.compute(
            noon.get(Calendar.YEAR),
            noon.get(Calendar.MONTH) + 1,
            noon.get(Calendar.DAY_OF_MONTH),
            p.first,
            p.second,
            offsetHours(noon.timeInMillis),
            method(),
            asr(),
            highLats(),
        )
    }

    @JvmStatic
    fun today(): PrayerTimes.Times? = timesOn(0)

    fun epochOf(dayShift: Int, slot: Slot, times: PrayerTimes.Times): Long? {
        val minutes = times.minutesOfDay(slot)
        if (minutes < 0) return null
        return startOfDay(dayShift).apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            add(Calendar.MINUTE, minutes)
        }.timeInMillis
    }

    data class Upcoming(val slot: Slot, val atMillis: Long, val alarmMillis: Long)

    // entiny: the pre-reminder shifts only the alarm, the announced time stays the real one
    fun nextUpcoming(now: Long = System.currentTimeMillis()): Upcoming? {
        val lead = InuConfig.PRAYER_PRE_MINUTES.value.coerceIn(0, 60) * 60_000L
        for (shift in 0..1) {
            val times = timesOn(shift) ?: return null
            var best: Upcoming? = null
            for (slot in NOTIFIABLE) {
                if (!notifies(slot)) continue
                val at = epochOf(shift, slot, times) ?: continue
                val alarm = at - lead
                if (alarm <= now) continue
                if (best == null || alarm < best.alarmMillis) best = Upcoming(slot, at, alarm)
            }
            if (best != null) return best
        }
        return null
    }

    fun formatClock(minutes: Int): String {
        if (minutes < 0) return "--:--"
        val hour = minutes / 60
        val minute = minutes % 60
        return if (is24Hour()) {
            String.format(java.util.Locale.US, "%02d:%02d", hour, minute)
        } else {
            val suffix = if (hour < 12) "AM" else "PM"
            String.format(java.util.Locale.US, "%d:%02d %s", ((hour + 11) % 12) + 1, minute, suffix)
        }
    }

    private fun is24Hour(): Boolean =
        android.text.format.DateFormat.is24HourFormat(org.telegram.messenger.ApplicationLoader.applicationContext)
}
