package desu.inugram.helpers.prayer

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.acos
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

object PrayerTimes {
    const val IMSAK_MINUTES = 10.0
    private const val RISE_SET_ANGLE = 0.833

    enum class Method(val fajr: Double, val isha: Double, val ishaMinutes: Boolean, val maghrib: Double, val maghribMinutes: Boolean, val jafariMidnight: Boolean) {
        JAFARI(18.0, 14.0, false, 4.0, false, true),
        TEHRAN(17.7, 14.0, false, 4.5, false, true),
        KARACHI(18.0, 18.0, false, 0.0, true, false),
        MAKKAH(18.5, 90.0, true, 0.0, true, false),
        EGYPT(19.5, 17.5, false, 0.0, true, false),
        ISNA(15.0, 15.0, false, 0.0, true, false),
        MWL(18.0, 17.0, false, 0.0, true, false),
    }

    enum class Asr(val factor: Int) { STANDARD(1), HANAFI(2) }

    enum class HighLats { NIGHT_MIDDLE, ANGLE_BASED, ONE_SEVENTH }

    enum class Slot { IMSAK, FAJR, SUNRISE, DHUHR, ASR, SUNSET, MAGHRIB, ISHA, MIDNIGHT }

    class Times(private val hours: DoubleArray) {
        operator fun get(slot: Slot): Double = hours[slot.ordinal]

        fun minutesOfDay(slot: Slot): Int {
            val value = hours[slot.ordinal]
            if (!value.isFinite()) return -1
            return (fixHour(value + 0.5 / 60) * 60).toInt()
        }
    }

    private fun fix(value: Double, range: Double): Double {
        val result = value - range * floor(value / range)
        return if (result < 0) result + range else result
    }

    private fun fixAngle(value: Double): Double = fix(value, 360.0)

    private fun fixHour(value: Double): Double = fix(value, 24.0)

    private fun timeDiff(from: Double, to: Double): Double = fix(to - from, 24.0)

    private fun dSin(deg: Double) = sin(deg * Math.PI / 180)

    private fun dCos(deg: Double) = cos(deg * Math.PI / 180)

    private fun dTan(deg: Double) = tan(deg * Math.PI / 180)

    private fun dArcsin(value: Double) = asin(value) * 180 / Math.PI

    private fun dArccos(value: Double) = acos(value) * 180 / Math.PI

    private fun dArctan2(y: Double, x: Double) = atan2(y, x) * 180 / Math.PI

    private fun dArccot(value: Double) = atan(1 / value) * 180 / Math.PI

    fun julianDate(year: Int, month: Int, day: Int): Double {
        var y = year
        var m = month
        if (m <= 2) {
            y -= 1
            m += 12
        }
        val a = floor(y / 100.0)
        return floor(365.25 * (y + 4716)) + floor(30.6001 * (m + 1)) + day + (2 - a + floor(a / 4)) - 1524.5
    }

    // entiny: the whole algorithm works in degrees and fractional hours, never in Date objects
    fun compute(
        year: Int,
        month: Int,
        day: Int,
        latitude: Double,
        longitude: Double,
        timezoneHours: Double,
        method: Method = Method.JAFARI,
        asr: Asr = Asr.STANDARD,
        highLats: HighLats = HighLats.NIGHT_MIDDLE,
    ): Times {
        val jDate = julianDate(year, month, day) - longitude / (15.0 * 24.0)

        fun declination(julian: Double): Double {
            val d = julian - 2451545.0
            val g = fixAngle(357.529 + 0.98560028 * d)
            val q = fixAngle(280.459 + 0.98564736 * d)
            val l = fixAngle(q + 1.915 * dSin(g) + 0.02 * dSin(2 * g))
            val e = 23.439 - 0.00000036 * d
            return dArcsin(dSin(e) * dSin(l))
        }

        fun equation(julian: Double): Double {
            val d = julian - 2451545.0
            val g = fixAngle(357.529 + 0.98560028 * d)
            val q = fixAngle(280.459 + 0.98564736 * d)
            val l = fixAngle(q + 1.915 * dSin(g) + 0.02 * dSin(2 * g))
            val e = 23.439 - 0.00000036 * d
            val rightAscension = dArctan2(dCos(e) * dSin(l), dCos(l)) / 15
            return q / 15 - fixHour(rightAscension)
        }

        fun midDay(time: Double): Double = fixHour(12 - equation(jDate + time))

        fun sunAngleTime(angle: Double, time: Double, ccw: Boolean = false): Double {
            val dec = declination(jDate + time)
            val noon = midDay(time)
            val hours = (1.0 / 15.0) * dArccos(
                (-dSin(angle) - dSin(dec) * dSin(latitude)) / (dCos(dec) * dCos(latitude)),
            )
            return if (ccw) noon - hours else noon + hours
        }

        fun asrTime(factor: Int, time: Double): Double {
            val dec = declination(jDate + time)
            val angle = -dArccot(factor + dTan(abs(latitude - dec)))
            return sunAngleTime(angle, time)
        }

        val imsakGuess = 5.0 / 24.0
        val fajrGuess = 5.0 / 24.0
        val sunriseGuess = 6.0 / 24.0
        val dhuhrGuess = 12.0 / 24.0
        val asrGuess = 13.0 / 24.0
        val sunsetGuess = 18.0 / 24.0

        var imsak = sunAngleTime(IMSAK_MINUTES, imsakGuess, ccw = true)
        var fajr = sunAngleTime(method.fajr, fajrGuess, ccw = true)
        var sunrise = sunAngleTime(RISE_SET_ANGLE, sunriseGuess, ccw = true)
        var dhuhr = midDay(dhuhrGuess)
        var asrValue = asrTime(asr.factor, asrGuess)
        var sunset = sunAngleTime(RISE_SET_ANGLE, sunsetGuess)
        var maghrib = sunAngleTime(method.maghrib, sunsetGuess)
        var isha = sunAngleTime(method.isha, sunsetGuess)

        val shift = timezoneHours - longitude / 15.0
        imsak += shift
        fajr += shift
        sunrise += shift
        dhuhr += shift
        asrValue += shift
        sunset += shift
        maghrib += shift
        isha += shift

        val night = timeDiff(sunset, sunrise)

        fun nightPortion(angle: Double): Double = when (highLats) {
            HighLats.ANGLE_BASED -> (angle / 60.0) * night
            HighLats.ONE_SEVENTH -> night / 7.0
            HighLats.NIGHT_MIDDLE -> night / 2.0
        }

        fun adjustHighLat(time: Double, base: Double, angle: Double, ccw: Boolean): Double {
            val portion = nightPortion(angle)
            val difference = if (ccw) timeDiff(time, base) else timeDiff(base, time)
            if (!time.isFinite() || difference > portion) return if (ccw) base - portion else base + portion
            return time
        }

        imsak = adjustHighLat(imsak, sunrise, IMSAK_MINUTES, ccw = true)
        fajr = adjustHighLat(fajr, sunrise, method.fajr, ccw = true)
        isha = adjustHighLat(isha, sunset, method.isha, ccw = false)
        maghrib = adjustHighLat(maghrib, sunset, method.maghrib, ccw = false)

        imsak = fajr - IMSAK_MINUTES / 60.0
        if (method.maghribMinutes) maghrib = sunset + method.maghrib / 60.0
        if (method.ishaMinutes) isha = maghrib + method.isha / 60.0

        val midnight = if (method.jafariMidnight) {
            sunset + timeDiff(sunset, fajr) / 2.0
        } else {
            sunset + timeDiff(sunset, sunrise) / 2.0
        }

        return Times(doubleArrayOf(imsak, fajr, sunrise, dhuhr, asrValue, sunset, maghrib, isha, midnight))
    }
}
