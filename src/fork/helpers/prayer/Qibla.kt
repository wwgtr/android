package desu.inugram.helpers.prayer

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

object Qibla {
    const val KAABA_LATITUDE = 21.4225
    const val KAABA_LONGITUDE = 39.8262

    // entiny: great-circle bearing, so the needle stays right far from Makkah where a flat-map bearing drifts
    @JvmStatic
    fun bearing(latitude: Double, longitude: Double): Double {
        val phi = Math.toRadians(latitude)
        val deltaLambda = Math.toRadians(KAABA_LONGITUDE - longitude)
        val kaabaPhi = Math.toRadians(KAABA_LATITUDE)
        val y = sin(deltaLambda)
        val x = cos(phi) * tan(kaabaPhi) - sin(phi) * cos(deltaLambda)
        val degrees = Math.toDegrees(atan2(y, x))
        return (degrees + 360.0) % 360.0
    }

    @JvmStatic
    fun bearingFromSaved(): Double? {
        val point = PrayerHelper.point() ?: return null
        return bearing(point.first, point.second)
    }

    @JvmStatic
    fun distanceKm(latitude: Double, longitude: Double): Double {
        val phi1 = Math.toRadians(latitude)
        val phi2 = Math.toRadians(KAABA_LATITUDE)
        val dPhi = phi2 - phi1
        val dLambda = Math.toRadians(KAABA_LONGITUDE - longitude)
        val a = sin(dPhi / 2) * sin(dPhi / 2) + cos(phi1) * cos(phi2) * sin(dLambda / 2) * sin(dLambda / 2)
        return 6371.0 * 2 * atan2(Math.sqrt(a), Math.sqrt(1 - a))
    }
}
