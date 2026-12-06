package desu.inugram.helpers.calls

import desu.inugram.InuConfig
import org.json.JSONObject
import org.telegram.messenger.FileLog
import org.telegram.messenger.voip.Instance

// entiny: hd calls: no data saving, the engine's own echo and noise processing, a higher opus ceiling for the legacy engine and 1080p camera capture
object CallQuality {
    @JvmStatic
    fun enabled(): Boolean = InuConfig.CALL_HD_QUALITY.value

    @JvmStatic
    fun dataSaving(mode: Int): Int = if (enabled()) Instance.DATA_SAVING_NEVER else mode

    @JvmStatic
    fun engineProcessing(stock: Boolean): Boolean = enabled() || stock

    @JvmStatic
    fun width(stock: Int): Int = if (enabled()) 1920 else stock

    @JvmStatic
    fun height(stock: Int): Int = if (enabled()) 1080 else stock

    @JvmStatic
    fun overlay(json: String?): String {
        if (!enabled()) return json ?: "{}"
        return try {
            val o = JSONObject(if (json.isNullOrBlank()) "{}" else json)
            o.put("use_system_aec", false)
            o.put("use_system_ns", false)
            for ((k, v) in LEGACY) o.put(k, maxOf(o.optInt(k, 0), v))
            o.toString()
        } catch (e: Throwable) {
            FileLog.e(e)
            json ?: "{}"
        }
    }

    // entiny: keys read by the libtgvoip engine that older peers fall back to; tgcalls ignores them
    private val LEGACY = listOf(
        "audio_init_bitrate" to 32000,
        "audio_max_bitrate" to 64000,
        "audio_min_bitrate" to 16000,
        "audio_init_bitrate_gprs" to 16000,
        "audio_max_bitrate_gprs" to 24000,
        "audio_init_bitrate_edge" to 24000,
        "audio_max_bitrate_edge" to 32000,
        "audio_init_bitrate_saving" to 32000,
        "audio_max_bitrate_saving" to 64000,
    )
}
