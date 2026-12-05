package desu.inugram.helpers.islamic

import android.media.AudioAttributes
import android.media.MediaPlayer
import desu.inugram.helpers.InuPrefs
import org.json.JSONObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.Utilities
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.util.Locale

// entiny: surah audio streams from mp3quran, the text comes from alquran.cloud and is cached; the last surah and position are kept so listening resumes where it stopped
object QuranPlayer {
    class Reciter(val nameAr: String, val nameEn: String, val base: String)

    val RECITERS = listOf(
        Reciter("مشاري العفاسي", "Mishary Alafasy", "https://server8.mp3quran.net/afs/"),
        Reciter("عبد الباسط عبد الصمد", "Abdul Basit", "https://server7.mp3quran.net/basit/"),
        Reciter("محمود خليل الحصري", "Al-Husary", "https://server13.mp3quran.net/husr/"),
        Reciter("محمد صديق المنشاوي", "Al-Minshawi", "https://server10.mp3quran.net/minsh/"),
        Reciter("عبد الرحمن السديس", "As-Sudais", "https://server11.mp3quran.net/sds/"),
        Reciter("ماهر المعيقلي", "Maher Al-Muaiqly", "https://server12.mp3quran.net/maher/"),
    )

    val SURAHS = listOf(
        "الفاتحة", "البقرة", "آل عمران", "النساء", "المائدة", "الأنعام", "الأعراف", "الأنفال", "التوبة", "يونس",
        "هود", "يوسف", "الرعد", "إبراهيم", "الحجر", "النحل", "الإسراء", "الكهف", "مريم", "طه",
        "الأنبياء", "الحج", "المؤمنون", "النور", "الفرقان", "الشعراء", "النمل", "القصص", "العنكبوت", "الروم",
        "لقمان", "السجدة", "الأحزاب", "سبأ", "فاطر", "يس", "الصافات", "ص", "الزمر", "غافر",
        "فصلت", "الشورى", "الزخرف", "الدخان", "الجاثية", "الأحقاف", "محمد", "الفتح", "الحجرات", "ق",
        "الذاريات", "الطور", "النجم", "القمر", "الرحمن", "الواقعة", "الحديد", "المجادلة", "الحشر", "الممتحنة",
        "الصف", "الجمعة", "المنافقون", "التغابن", "الطلاق", "التحريم", "الملك", "القلم", "الحاقة", "المعارج",
        "نوح", "الجن", "المزمل", "المدثر", "القيامة", "الإنسان", "المرسلات", "النبأ", "النازعات", "عبس",
        "التكوير", "الانفطار", "المطففين", "الانشقاق", "البروج", "الطارق", "الأعلى", "الغاشية", "الفجر", "البلد",
        "الشمس", "الليل", "الضحى", "الشرح", "التين", "العلق", "القدر", "البينة", "الزلزلة", "العاديات",
        "القارعة", "التكاثر", "العصر", "الهمزة", "الفيل", "قريش", "الماعون", "الكوثر", "الكافرون", "النصر",
        "المسد", "الإخلاص", "الفلق", "الناس",
    )

    private val prefs by lazy { InuPrefs.of("inugram_quran") }
    private var player: MediaPlayer? = null
    private val sleep = Runnable { stop() }
    var listener: (() -> Unit)? = null

    var reciter: Int
        get() = prefs.getInt("reciter", 0).coerceIn(0, RECITERS.size - 1)
        set(v) { prefs.edit().putInt("reciter", v).apply() }

    val lastSurah: Int get() = prefs.getInt("surah", 0)
    val lastPosition: Int get() = prefs.getInt("position", 0)
    var playingSurah = 0
        private set

    fun isPlaying(): Boolean = player?.isPlaying == true

    fun play(surah: Int, fromMs: Int = 0, onError: (() -> Unit)? = null) {
        stop(save = true)
        val url = RECITERS[reciter].base + String.format(Locale.US, "%03d.mp3", surah)
        try {
            val p = MediaPlayer()
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            p.setDataSource(url)
            p.setOnPreparedListener {
                if (fromMs > 0) it.seekTo(fromMs)
                it.start()
                listener?.invoke()
            }
            p.setOnCompletionListener {
                prefs.edit().putInt("position", 0).apply()
                if (surah < 114 && prefs.getBoolean("continue", true)) play(surah + 1) else stop()
            }
            p.setOnErrorListener { _, _, _ ->
                stop()
                onError?.invoke()
                true
            }
            player = p
            playingSurah = surah
            prefs.edit().putInt("surah", surah).apply()
            p.prepareAsync()
        } catch (e: Throwable) {
            FileLog.e(e)
            onError?.invoke()
        }
        listener?.invoke()
    }

    fun toggle() {
        val p = player ?: return
        if (p.isPlaying) {
            p.pause()
            prefs.edit().putInt("position", p.currentPosition).apply()
        } else {
            p.start()
        }
        listener?.invoke()
    }

    fun stop(save: Boolean = true) {
        AndroidUtilities.cancelRunOnUIThread(sleep)
        val p = player ?: return
        if (save) runCatching { prefs.edit().putInt("position", p.currentPosition).apply() }
        runCatching { p.stop() }
        p.release()
        player = null
        playingSurah = 0
        listener?.invoke()
    }

    fun sleepIn(minutes: Int) {
        AndroidUtilities.cancelRunOnUIThread(sleep)
        if (minutes > 0) AndroidUtilities.runOnUIThread(sleep, minutes * 60_000L)
    }

    // entiny: Proxy.NO_PROXY keeps the leak guard from blocking this plain web request
    fun loadText(surah: Int, done: (List<String>?) -> Unit) {
        prefs.getString("text_$surah", null)?.let { cached ->
            done(cached.split('\u0001'))
            return
        }
        Utilities.globalQueue.postRunnable {
            val result = try {
                val conn = URL("https://api.alquran.cloud/v1/surah/$surah/quran-uthmani").openConnection(Proxy.NO_PROXY) as HttpURLConnection
                conn.connectTimeout = 15_000
                conn.readTimeout = 20_000
                val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val ayahs = json.getJSONObject("data").getJSONArray("ayahs")
                List(ayahs.length()) { ayahs.getJSONObject(it).getString("text") }
            } catch (e: Throwable) {
                FileLog.e(e)
                null
            }
            if (result != null) prefs.edit().putString("text_$surah", result.joinToString("\u0001")).apply()
            AndroidUtilities.runOnUIThread { done(result) }
        }
    }

    // ---- daily wird, counted in surahs read

    val wirdTarget: Int get() = prefs.getInt("wird_target", 0)
    fun setWirdTarget(v: Int) = prefs.edit().putInt("wird_target", v).apply()

    private fun todayKey(): String {
        val c = java.util.Calendar.getInstance()
        return "wird_${c.get(java.util.Calendar.YEAR)}_${c.get(java.util.Calendar.DAY_OF_YEAR)}"
    }

    val wirdToday: Int get() = prefs.getInt(todayKey(), 0)
    fun markRead() = prefs.edit().putInt(todayKey(), wirdToday + 1).putInt("read_total", prefs.getInt("read_total", 0) + 1).apply()
    val readTotal: Int get() = prefs.getInt("read_total", 0)
}
