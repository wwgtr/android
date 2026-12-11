package desu.inugram.helpers.hadith

import desu.inugram.helpers.InuPrefs
import org.json.JSONArray
import org.json.JSONObject
import org.telegram.messenger.FileLog
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.zip.GZIPInputStream

// entiny: the free inoor daily-hadith endpoint returns one hadith a day; the exact json keys are not documented, so the parser walks the whole response and keeps the arabic matn, an explanation and a source wherever they sit
object HadithHelper {
    private const val URL_DAILY = "https://hadith.inoor.ir/service/api/hadith/DailyHadith"

    data class Hadith(val matn: String, val sharh: String?, val source: String?)

    private val prefs by lazy { InuPrefs.of("inugram_hadith") }

    private fun todayKey(): String {
        val c = Calendar.getInstance()
        return "%04d-%02d-%02d".format(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
    }

    @JvmStatic
    fun cached(): Hadith? {
        if (prefs.getString("day", "") != todayKey()) return null
        val matn = prefs.getString("matn", "")?.takeIf { it.isNotBlank() } ?: return null
        return Hadith(matn, prefs.getString("sharh", "")?.takeIf { it.isNotBlank() }, prefs.getString("source", "")?.takeIf { it.isNotBlank() })
    }

    // entiny: runs on a background thread; returns today's hadith, from cache first, otherwise fetched and stored
    @JvmStatic
    fun fetch(): Hadith? {
        cached()?.let { return it }
        val body = download() ?: return null
        val hadith = parse(body) ?: return null
        prefs.edit()
            .putString("day", todayKey())
            .putString("matn", hadith.matn)
            .putString("sharh", hadith.sharh ?: "")
            .putString("source", hadith.source ?: "")
            .apply()
        return hadith
    }

    private fun download(): String? {
        return try {
            val conn = URL(URL_DAILY).openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("Accept-Encoding", "gzip")
            conn.setRequestProperty("User-Agent", "Mozilla/5.0")
            val code = conn.responseCode
            val raw = (if (code in 200..299) conn.inputStream else conn.errorStream) ?: return null
            val stream = if (conn.contentEncoding?.contains("gzip", true) == true) GZIPInputStream(raw) else raw
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val n = stream.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > 2_000_000) break
            }
            conn.disconnect()
            if (code !in 200..299) return null
            out.toString("UTF-8")
        } catch (e: Exception) {
            FileLog.e(e)
            null
        }
    }

    private val ARABIC = Regex("[\\u0600-\\u06FF]")
    private val MATN_KEYS = Regex("(matn|hadith|text|content|arab|متن)", RegexOption.IGNORE_CASE)
    private val SHARH_KEYS = Regex("(sharh|sharch|explain|descriptio|bayan|tozih|tozihat|tarjom|translat|mean|شرح|بيان|ترجم)", RegexOption.IGNORE_CASE)
    private val SOURCE_KEYS = Regex("(book|source|ketab|kitab|masdar|referenc|narrat|ravi|rawi|moalef|author|مصدر|كتاب|راوي)", RegexOption.IGNORE_CASE)
    private val HTML = Regex("<[^>]+>")

    private data class Field(val key: String, val value: String)

    fun parse(body: String): Hadith? {
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val fields = ArrayList<Field>()
        walk("", root, fields)
        val arabic = fields.filter { ARABIC.containsMatchIn(it.value) }
        if (arabic.isEmpty()) return null
        val matnField = arabic.filter { MATN_KEYS.containsMatchIn(it.key) }.maxByOrNull { it.value.length }
            ?: arabic.maxByOrNull { it.value.length }!!
        val sharh = arabic.filter { it !== matnField && SHARH_KEYS.containsMatchIn(it.key) }
            .maxByOrNull { it.value.length }?.value
            ?: arabic.filter { it !== matnField && it.value.length >= 40 && !SOURCE_KEYS.containsMatchIn(it.key) }
                .maxByOrNull { it.value.length }?.value
        val source = fields.filter { it !== matnField && SOURCE_KEYS.containsMatchIn(it.key) }
            .map { it.value.trim() }.firstOrNull { it.isNotBlank() && it.length <= 120 }
        return Hadith(clean(matnField.value), sharh?.let { clean(it) }?.takeIf { it != clean(matnField.value) }, source?.let { clean(it) })
    }

    private fun clean(text: String): String = HTML.replace(text, " ").replace("&nbsp;", " ")
        .replace(Regex("\\s+"), " ").trim()

    private fun walk(key: String, node: Any?, out: ArrayList<Field>) {
        when (node) {
            is JSONObject -> for (k in node.keys()) walk(k, node.opt(k), out)
            is JSONArray -> for (i in 0 until node.length()) walk(key, node.opt(i), out)
            is String -> if (node.isNotBlank()) out.add(Field(key, node))
        }
    }
}
