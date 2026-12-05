package desu.inugram.helpers.prayer

import desu.inugram.helpers.Http
import desu.inugram.helpers.InuPrefs
import desu.inugram.helpers.prayer.PrayerTimes.Slot
import org.json.JSONObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.Utilities
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

// entiny: today's times from the alkafeel json endpoint that hmomen documents; slots it does not send stay on the local calculation, which already matches the hmomen client
object HmomenPrayerSource {
    private const val ENDPOINT = "https://hq.alkafeel.net/Api/init/init.php?v=jsonPrayerTimes"
    private const val RETRY_GAP_MS = 3L * 60 * 60 * 1000
    private val FIELDS = linkedMapOf("fajir" to Slot.FAJR, "sunrise" to Slot.SUNRISE, "doher" to Slot.DHUHR, "sunset" to Slot.SUNSET, "maghrib" to Slot.MAGHRIB)
    private val prefs by lazy { InuPrefs.of("inugram_prayer_online") }

    @Volatile
    private var running = false

    private fun dayKey(c: Calendar): String = String.format(Locale.US, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))

    private fun placeKey(lat: Double, lon: Double): String = String.format(Locale.US, "%.2f,%.2f", lat, lon)

    private fun offsetHours(): Double = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 3_600_000.0

    // entiny: true when today's values for this place came from the endpoint
    fun isOnline(): Boolean {
        val p = PrayerHelper.point() ?: return false
        return prefs.contains("t_${dayKey(Calendar.getInstance())}_${placeKey(p.first, p.second)}")
    }

    fun refresh(force: Boolean = false, onDone: (() -> Unit)? = null) {
        val p = PrayerHelper.point() ?: return
        val today = Calendar.getInstance()
        val key = "t_${dayKey(today)}_${placeKey(p.first, p.second)}"
        if (prefs.contains(key) || running) return
        if (!force && System.currentTimeMillis() - prefs.getLong("last_try", 0L) < RETRY_GAP_MS) return
        running = true
        prefs.edit().putLong("last_try", System.currentTimeMillis()).apply()
        Utilities.globalQueue.postRunnable {
            try {
                val offset = offsetHours()
                val tz = (if (offset >= 0) "+" else "") + if (offset % 1.0 == 0.0) offset.toInt().toString() else String.format(Locale.US, "%.1f", offset)
                val url = ENDPOINT + "&timezone=" + java.net.URLEncoder.encode(tz, "UTF-8") +
                    String.format(Locale.US, "&long=%.7f&lati=%.7f", p.second, p.first)
                var delay = 2_000L
                for (attempt in 0 until 3) {
                    val parsed = try {
                        val response = Http.request(url, connectTimeout = 10_000, readTimeout = 10_000)
                        if (response.code in 200..299) parse(response.body) else null
                    } catch (e: Throwable) {
                        null
                    }
                    if (!parsed.isNullOrEmpty()) {
                        val json = JSONObject()
                        for ((slot, minutes) in parsed) json.put(slot.name, minutes)
                        prefs.edit().putString(key, json.toString()).apply()
                        AndroidUtilities.runOnUIThread {
                            AdhanScheduler.reschedule()
                            onDone?.invoke()
                        }
                        return@postRunnable
                    }
                    Thread.sleep(delay + (Math.random() * 500).toLong())
                    delay *= 2
                }
            } catch (e: Throwable) {
                FileLog.e(e)
            } finally {
                running = false
            }
            AndroidUtilities.runOnUIThread { onDone?.invoke() }
        }
    }

    // entiny: the endpoint returns clock strings; arabic digits and 12h values are normalised later against the local time
    private fun parse(body: String): Map<Slot, Int>? {
        if (body.isBlank()) return null
        val obj = try { JSONObject(body.trim()) } catch (_: Throwable) { return null }
        val out = LinkedHashMap<Slot, Int>()
        for ((field, slot) in FIELDS) {
            val raw = obj.optString(field)
            if (raw.isEmpty()) continue
            val ascii = buildString { for (c in raw) append(if (c in '٠'..'٩') ('0' + (c - '٠')) else if (c in '۰'..'۹') ('0' + (c - '۰')) else c) }
            val m = Regex("(\\d{1,2})\\s*[:٫.]\\s*(\\d{2})").find(ascii) ?: continue
            val h = m.groupValues[1].toInt()
            val min = m.groupValues[2].toInt()
            if (h > 23 || min > 59) continue
            out[slot] = h * 60 + min
        }
        return out.ifEmpty { null }
    }

    // entiny: applies today's endpoint values over the local result, picking am or pm by whichever sits nearer the local time
    fun overlay(dayShift: Int, local: PrayerTimes.Times): PrayerTimes.Times {
        if (dayShift != 0) return local
        val p = PrayerHelper.point() ?: return local
        val raw = prefs.getString("t_${dayKey(Calendar.getInstance())}_${placeKey(p.first, p.second)}", null) ?: return local
        val json = try { JSONObject(raw) } catch (_: Throwable) { return local }
        val hours = DoubleArray(Slot.entries.size) { local[Slot.entries[it]] }
        for (slot in FIELDS.values) {
            if (!json.has(slot.name)) continue
            val minutes = json.optInt(slot.name, -1)
            if (minutes < 0) continue
            val localHours = hours[slot.ordinal]
            val a = minutes / 60.0
            val b = a + 12.0
            val chosen = if (!localHours.isFinite() || abs(a - localHours) <= abs(b - localHours)) a else b
            if (localHours.isFinite() && abs(chosen - localHours) > 1.0) continue
            hours[slot.ordinal] = chosen
        }
        if (json.has(Slot.FAJR.name)) hours[Slot.IMSAK.ordinal] = hours[Slot.FAJR.ordinal] - PrayerTimes.IMSAK_MINUTES / 60.0
        return PrayerTimes.Times(hours)
    }
}
