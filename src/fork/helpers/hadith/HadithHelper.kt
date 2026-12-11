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
    // entiny: the inoor hadith object uses these keys (seen in their ElasticHadithList export): text is the arabic matn, qaelTitleList the speaker, bookTitle the source, and an explanation sits under a sharh/explanation key when hasExplanation is true
    private val SHARH_KEYS = Regex("(sharh|sharch|explanation|explain|شرح)", RegexOption.IGNORE_CASE)
    private val HTML = Regex("<[^>]+>")

    private data class Field(val key: String, val value: String)

    fun parse(body: String): Hadith? {
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
        // entiny: DailyHadith wraps the hadith differently from the list endpoint, so find the object that actually carries the matn
        val obj = findHadithObject(root)
        val matn = (obj?.let { arabicText(it) }) ?: longestArabic(root) ?: return null
        val sharh = obj?.let { explanationOf(it) } ?: longestArabicUnder(root, SHARH_KEYS)
        val source = obj?.let { sourceOf(it) }
        val cleanMatn = clean(matn)
        if (cleanMatn.isBlank() || !ARABIC.containsMatchIn(cleanMatn)) return null
        return Hadith(cleanMatn, sharh?.let { clean(it) }?.takeIf { it.isNotBlank() && it != cleanMatn }, source?.let { clean(it) }?.takeIf { it.isNotBlank() })
    }

    // entiny: the hadith object is the one holding an arabic "text" field, wherever inoor nests it
    private fun findHadithObject(node: Any?): JSONObject? {
        when (node) {
            is JSONObject -> {
                val text = node.optString("text", "")
                if (ARABIC.containsMatchIn(text)) return node
                for (k in node.keys()) findHadithObject(node.opt(k))?.let { return it }
            }
            is JSONArray -> for (i in 0 until node.length()) findHadithObject(node.opt(i))?.let { return it }
        }
        return null
    }

    private fun arabicText(obj: JSONObject): String? {
        obj.optString("text", "").takeIf { ARABIC.containsMatchIn(it) }?.let { return it }
        val high = obj.optJSONArray("highLight")
        if (high != null) for (i in 0 until high.length()) {
            val h = high.optString(i, "")
            if (ARABIC.containsMatchIn(h)) return h
        }
        return null
    }

    private fun explanationOf(obj: JSONObject): String? {
        for (k in obj.keys()) if (SHARH_KEYS.containsMatchIn(k)) {
            val v = obj.opt(k)
            val text = when (v) {
                is String -> v
                is JSONArray -> (0 until v.length()).joinToString(" ") { v.optString(it, "") }
                is JSONObject -> v.optString("text", "")
                else -> ""
            }
            if (ARABIC.containsMatchIn(text)) return text
        }
        return null
    }

    private fun sourceOf(obj: JSONObject): String? {
        val book = obj.optString("bookTitle", "").ifBlank { obj.optString("bookTitleShort", "") }
        val speaker = obj.optJSONArray("qaelTitleList")?.let { arr ->
            (0 until arr.length()).map { arr.optString(it, "") }.firstOrNull { it.isNotBlank() }
        } ?: obj.optString("qaelTitle", "")
        return listOf(speaker, book).filter { it.isNotBlank() }.joinToString(" — ").ifBlank { null }
    }

    private fun longestArabic(root: Any?): String? {
        val fields = ArrayList<Field>(); walk("", root, fields)
        return fields.map { it.value }.filter { ARABIC.containsMatchIn(it) }.maxByOrNull { it.length }
    }

    private fun longestArabicUnder(root: Any?, keys: Regex): String? {
        val fields = ArrayList<Field>(); walk("", root, fields)
        return fields.filter { keys.containsMatchIn(it.key) && ARABIC.containsMatchIn(it.value) }.maxByOrNull { it.value.length }?.value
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
