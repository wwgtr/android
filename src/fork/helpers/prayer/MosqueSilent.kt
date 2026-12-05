package desu.inugram.helpers.prayer

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.media.AudioManager
import androidx.core.content.ContextCompat
import desu.inugram.InuConfig
import desu.inugram.helpers.InuPrefs
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog

// entiny: a proximity alert around the chosen mosque switches the ringer to silent (or vibrate without do-not-disturb access) on arrival and restores it on leaving
object MosqueSilent {
    private const val RADIUS_M = 90f
    private const val ACTION = "desu.inugram.MOSQUE_PROXIMITY"
    private val prefs by lazy { InuPrefs.of("inugram_mosque") }

    fun point(): Pair<Double, Double>? {
        val lat = prefs.getString("lat", null)?.toDoubleOrNull() ?: return null
        val lon = prefs.getString("lon", null)?.toDoubleOrNull() ?: return null
        return lat to lon
    }

    fun setPoint(lat: Double, lon: Double) {
        prefs.edit().putString("lat", lat.toString()).putString("lon", lon.toString()).apply()
        sync()
    }

    private fun pending(context: Context): PendingIntent =
        PendingIntent.getBroadcast(context, 7701, Intent(context, MosqueReceiver::class.java).setAction(ACTION), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)

    @JvmStatic
    fun sync() {
        val context = ApplicationLoader.applicationContext ?: return
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        try {
            lm.removeProximityAlert(pending(context))
            val p = point()
            if (!InuConfig.MOSQUE_SILENT.value || p == null) return
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
            lm.addProximityAlert(p.first, p.second, RADIUS_M, -1, pending(context))
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    fun onProximity(context: Context, entering: Boolean) {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        try {
            if (entering) {
                if (!prefs.contains("previous")) prefs.edit().putInt("previous", audio.ringerMode).apply()
                val silentAllowed = nm?.isNotificationPolicyAccessGranted == true
                val mode = if (silentAllowed) AudioManager.RINGER_MODE_SILENT else AudioManager.RINGER_MODE_VIBRATE
                audio.ringerMode = mode
                prefs.edit().putInt("applied", mode).apply()
            } else {
                val previous = prefs.getInt("previous", AudioManager.RINGER_MODE_NORMAL)
                val applied = prefs.getInt("applied", -1)
                prefs.edit().remove("previous").remove("applied").apply()
                // entiny: if the ringer was changed by hand while inside the mosque, that choice is kept instead of being overwritten
                if (applied == -1 || audio.ringerMode == applied) audio.ringerMode = previous
            }
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }
}

class MosqueReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!InuConfig.MOSQUE_SILENT.value) return
        MosqueSilent.onProximity(context, intent.getBooleanExtra(LocationManager.KEY_PROXIMITY_ENTERING, false))
    }
}
