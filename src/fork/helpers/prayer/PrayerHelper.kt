package desu.inugram.helpers.prayer

import desu.inugram.InuConfig
import desu.inugram.helpers.prayer.PrayerTimes.Slot
import org.telegram.messenger.LocaleController
import java.util.Calendar
import java.util.TimeZone
import org.telegram.messenger.R

object PrayerHelper {
    val NOTIFIABLE = listOf(Slot.FAJR, Slot.SUNRISE, Slot.DHUHR, Slot.ASR, Slot.MAGHRIB, Slot.ISHA)
    private val ALARM_SLOTS = listOf(Slot.IMSAK) + NOTIFIABLE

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
        HmomenPrayerSource.refresh(force = true)
    }

    @JvmStatic
    fun locationLabel(): CharSequence {
        val p = point() ?: return LocaleController.getString(R.string.InuPrayerLocationNotSet)
        val address = InuConfig.PRAYER_LOCATION_ADDRESS.value
        return if (address.isNotEmpty()) address else String.format(java.util.Locale.US, "%.4f, %.4f", p.first, p.second)
    }

    const val MADHAB_JAFARI = 0
    const val MADHAB_SUNNI = 1

    val JAFARI_METHODS = listOf(PrayerTimes.Method.JAFARI, PrayerTimes.Method.TEHRAN)
    val SUNNI_METHODS = listOf(
        PrayerTimes.Method.MWL,
        PrayerTimes.Method.MAKKAH,
        PrayerTimes.Method.EGYPT,
        PrayerTimes.Method.KARACHI,
        PrayerTimes.Method.ISNA,
    )

    @JvmStatic
    fun isJafari(): Boolean = InuConfig.PRAYER_MADHAB.value != MADHAB_SUNNI

    fun methodsForMadhab(): List<PrayerTimes.Method> = if (isJafari()) JAFARI_METHODS else SUNNI_METHODS

    // entiny: a method stored under the other madhab falls back to this madhab's first one instead of mixing rules
    fun method(): PrayerTimes.Method {
        val stored = PrayerTimes.Method.entries.getOrNull(InuConfig.PRAYER_METHOD.value)
        val allowed = methodsForMadhab()
        return if (stored != null && stored in allowed) stored else allowed.first()
    }

    fun setMethod(method: PrayerTimes.Method) {
        InuConfig.PRAYER_METHOD.value = method.ordinal
        AdhanScheduler.reschedule()
    }

    fun setMadhab(madhab: Int) {
        InuConfig.PRAYER_MADHAB.value = madhab
        AdhanScheduler.reschedule()
    }

    // entiny: jafari asr is the one-shadow rule, the hanafi choice exists only for sunni
    fun asr(): PrayerTimes.Asr {
        if (isJafari()) return PrayerTimes.Asr.STANDARD
        return PrayerTimes.Asr.entries.getOrElse(InuConfig.PRAYER_ASR.value) { PrayerTimes.Asr.STANDARD }
    }

    // entiny: ramadan follows the hijri month unless the user forces it on or off
    @JvmStatic
    fun isRamadanActive(): Boolean = when (InuConfig.PRAYER_RAMADAN.value) {
        RAMADAN_ALWAYS -> true
        RAMADAN_AUTO -> HijriDate.today(InuConfig.HIJRI_ADJUST.value).month == 9
        else -> false
    }

    const val RAMADAN_OFF = 0
    const val RAMADAN_AUTO = 1
    const val RAMADAN_ALWAYS = 2

    fun highLats(): PrayerTimes.HighLats =
        PrayerTimes.HighLats.entries.getOrElse(InuConfig.PRAYER_HIGH_LATS.value) { PrayerTimes.HighLats.NIGHT_MIDDLE }

    fun notifies(slot: Slot): Boolean = when (slot) {
        Slot.FAJR -> InuConfig.PRAYER_NOTIFY_FAJR.value
        Slot.SUNRISE -> InuConfig.PRAYER_NOTIFY_SUNRISE.value
        Slot.DHUHR -> InuConfig.PRAYER_NOTIFY_DHUHR.value
        Slot.ASR -> InuConfig.PRAYER_NOTIFY_ASR.value
        Slot.MAGHRIB -> InuConfig.PRAYER_NOTIFY_MAGHRIB.value
        Slot.ISHA -> InuConfig.PRAYER_NOTIFY_ISHA.value
        Slot.IMSAK -> isRamadanActive() && InuConfig.PRAYER_SUHOOR_MINUTES.value > 0
        else -> false
    }

    private fun leadMillis(slot: Slot): Long =
        if (slot == Slot.IMSAK) InuConfig.PRAYER_SUHOOR_MINUTES.value.coerceIn(0, 120) * 60_000L
        else InuConfig.PRAYER_PRE_MINUTES.value.coerceIn(0, 60) * 60_000L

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
        val local = PrayerTimes.compute(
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
        return HmomenPrayerSource.overlay(dayShift, local)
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
        for (shift in 0..1) {
            val times = timesOn(shift) ?: return null
            var best: Upcoming? = null
            for (slot in ALARM_SLOTS) {
                if (!notifies(slot)) continue
                val at = epochOf(shift, slot, times) ?: continue
                val alarm = at - leadMillis(slot)
                if (alarm <= now) continue
                if (best == null || alarm < best.alarmMillis) best = Upcoming(slot, at, alarm)
            }
            if (best != null) return best
        }
        return null
    }

    // entiny: arabic-indic digits with ص and م, the way prayer times are printed in arabic timetables
    fun arabicDigits(text: String): String = buildString(text.length) {
        for (c in text) append(if (c in '0'..'9') ('٠' + (c - '0')) else c)
    }

    fun useArabicNumerals(): Boolean = InuConfig.PRAYER_ARABIC_NUMERALS.value && LocaleController.isRTL

    fun formatClock(minutes: Int): String {
        if (minutes < 0) return "--:--"
        val hour = minutes / 60
        val minute = minutes % 60
        if (useArabicNumerals()) {
            val suffix = if (hour < 12) "ص" else "م"
            return arabicDigits(String.format(java.util.Locale.US, "%d:%02d", ((hour + 11) % 12) + 1, minute)) + " " + suffix
        }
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
