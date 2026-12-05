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

object PrayerLocationHelper {
    // entiny: moving under 3 km does not shift any prayer by a minute, so the schedule is left alone
    private const val MIN_MOVE_METERS = 3_000f

    @JvmStatic
    fun isAuto(): Boolean = InuConfig.PRAYER_LOCATION_AUTO.value

    private var pendingDone: ((Boolean) -> Unit)? = null
    private val permissionObserver = object : org.telegram.messenger.NotificationCenter.NotificationCenterDelegate {
        override fun didReceivedNotification(id: Int, account: Int, vararg args: Any?) {
            org.telegram.messenger.NotificationCenter.getGlobalInstance().removeObserver(this, org.telegram.messenger.NotificationCenter.locationPermissionGranted)
            org.telegram.messenger.NotificationCenter.getGlobalInstance().removeObserver(this, org.telegram.messenger.NotificationCenter.locationPermissionDenied)
            val done = pendingDone ?: return
            pendingDone = null
            if (id == org.telegram.messenger.NotificationCenter.locationPermissionGranted) locate(done) else done(false)
        }
    }

    // entiny: asks for the permission itself, then takes one real fix from gps or the network, whichever answers first
    fun requestAuto(activity: android.app.Activity?, onDone: (Boolean) -> Unit) {
        val context = activity ?: ApplicationLoader.applicationContext ?: return onDone(false)
        if (hasPermission(context)) {
            locate(onDone)
            return
        }
        if (activity == null || android.os.Build.VERSION.SDK_INT < 23) return onDone(false)
        pendingDone = onDone
        val nc = org.telegram.messenger.NotificationCenter.getGlobalInstance()
        nc.addObserver(permissionObserver, org.telegram.messenger.NotificationCenter.locationPermissionGranted)
        nc.addObserver(permissionObserver, org.telegram.messenger.NotificationCenter.locationPermissionDenied)
        activity.requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), org.telegram.ui.BasePermissionsActivity.REQUEST_CODE_GEOLOCATION)
    }

    fun isLocationServiceOn(): Boolean {
        val manager = ApplicationLoader.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return false
        return try {
            manager.isProviderEnabled(LocationManager.GPS_PROVIDER) || manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        } catch (_: Throwable) {
            false
        }
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun locate(onDone: (Boolean) -> Unit) {
        val context = ApplicationLoader.applicationContext
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return onDone(false)
        if (!hasPermission(context) || !isLocationServiceOn()) return onDone(false)
        val finished = java.util.concurrent.atomic.AtomicBoolean(false)
        val listeners = ArrayList<android.location.LocationListener>()
        fun finish(location: Location?) {
            if (!finished.compareAndSet(false, true)) return
            for (l in listeners) try { manager.removeUpdates(l) } catch (_: Throwable) {}
            val best = location ?: lastKnown(manager)
            if (best == null) {
                org.telegram.messenger.AndroidUtilities.runOnUIThread { onDone(false) }
                return
            }
            InuConfig.PRAYER_LOCATION_AUTO.value = true
            org.telegram.messenger.AndroidUtilities.runOnUIThread {
                store(best, force = true)
                onDone(true)
            }
            resolveAddress(best)
        }
        try {
            for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                if (!manager.isProviderEnabled(provider)) continue
                val listener = android.location.LocationListener { finish(it) }
                listeners.add(listener)
                manager.requestLocationUpdates(provider, 0L, 0f, listener, android.os.Looper.getMainLooper())
            }
        } catch (e: Throwable) {
            FileLog.e(e)
        }
        // entiny: indoors gps may never answer, so a recent last fix is used after the wait
        org.telegram.messenger.AndroidUtilities.runOnUIThread({ finish(null) }, 20_000L)
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun lastKnown(manager: LocationManager): Location? {
        var best: Location? = null
        try {
            for (provider in manager.getProviders(true)) {
                val candidate = manager.getLastKnownLocation(provider) ?: continue
                if (best == null || candidate.time > best.time) best = candidate
            }
        } catch (_: Throwable) {
        }
        return best
    }

    fun describe(latitude: Double, longitude: Double) {
        resolveAddress(Location("manual").apply { this.latitude = latitude; this.longitude = longitude })
    }

    // entiny: the city name is a nicety, any geocoder failure keeps the coordinates label
    private fun resolveAddress(location: Location) {
        org.telegram.messenger.Utilities.globalQueue.postRunnable {
            try {
                if (!android.location.Geocoder.isPresent()) return@postRunnable
                @Suppress("DEPRECATION")
                val list = android.location.Geocoder(ApplicationLoader.applicationContext, java.util.Locale.getDefault()).getFromLocation(location.latitude, location.longitude, 1)
                val a = list?.firstOrNull() ?: return@postRunnable
                val label = listOfNotNull(a.locality ?: a.subAdminArea, a.adminArea, a.countryName).distinct().joinToString("، ")
                if (label.isNotEmpty()) org.telegram.messenger.AndroidUtilities.runOnUIThread {
                    InuConfig.PRAYER_LOCATION_ADDRESS.value = label
                }
            } catch (_: Throwable) {
            }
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
