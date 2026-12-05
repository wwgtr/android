package desu.inugram.helpers.prayer

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import androidx.core.content.ContextCompat
import desu.inugram.InuConfig
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.ui.Stories.recorder.Weather

object PrayerLocationHelper {
    // entiny: moving under 3 km does not shift any prayer by a minute, so the schedule is left alone
    private const val MIN_MOVE_METERS = 3_000f

    @JvmStatic
    fun isAuto(): Boolean = InuConfig.PRAYER_LOCATION_AUTO.value

    // entiny: stock Weather already owns the permission prompt, the gps-off dialog and the single fix
    fun requestAuto(onDone: (Boolean) -> Unit) {
        try {
            Weather.getUserLocation(true) { location ->
                if (location == null) {
                    onDone(false)
                } else {
                    InuConfig.PRAYER_LOCATION_AUTO.value = true
                    store(location, force = true)
                    onDone(true)
                }
            }
        } catch (e: Throwable) {
            FileLog.e(e)
            onDone(false)
        }
    }

    fun useManual() {
        InuConfig.PRAYER_LOCATION_AUTO.value = false
    }

    @JvmStatic
    fun refreshSilently() {
        if (!isAuto()) return
        val context = ApplicationLoader.applicationContext ?: return
        if (!hasPermission(context)) return
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        try {
            var best: Location? = null
            for (provider in manager.getProviders(true)) {
                val candidate = manager.getLastKnownLocation(provider) ?: continue
                if (best == null || candidate.time > best.time) best = candidate
            }
            best?.let { store(it, force = false) }
        } catch (e: SecurityException) {
            FileLog.e(e)
        }
    }

    private fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun store(location: Location, force: Boolean) {
        val current = PrayerHelper.point()
        if (!force && current != null) {
            val result = FloatArray(1)
            Location.distanceBetween(current.first, current.second, location.latitude, location.longitude, result)
            if (result[0] < MIN_MOVE_METERS) return
        }
        PrayerHelper.setPoint(location.latitude, location.longitude, null)
    }
}
