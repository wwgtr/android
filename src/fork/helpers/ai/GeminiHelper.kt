package desu.inugram.helpers.ai

import org.json.JSONArray
import org.json.JSONObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

// entiny: talks to the gemini api directly with the user's key — text only, so it is fast and uses almost no data; runs off the main thread and calls back on it
object GeminiHelper {
    private val worker = Executors.newSingleThreadExecutor()
    private const val ENDPOINT = "https://generativelanguage.googleapis.com/v1beta/models/%s:generateContent?key=%s"

    fun interface Callback {
        fun onResult(text: String?, error: String?)
    }

    fun generate(prompt: String, callback: Callback) {
        val key = AiStore.apiKey()
        if (key == null) {
            callback.onResult(null, LocaleController.getString(R.string.InuAiNoKey))
            return
        }
        worker.execute {
            val (text, error) = try {
                request(AiStore.model(), key, prompt)
            } catch (e: Throwable) {
                FileLog.e(e)
                null to LocaleController.getString(R.string.InuAiError)
            }
            AndroidUtilities.runOnUIThread { callback.onResult(text, error) }
        }
    }

    private fun request(model: String, key: String, prompt: String): Pair<String?, String?> {
        val body = JSONObject().put(
            "contents",
            JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))),
        ).toString()
        val conn = URL(ENDPOINT.format(model, key)).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 15_000
        conn.readTimeout = 60_000
        conn.setRequestProperty("Content-Type", "application/json")
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val raw = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
        conn.disconnect()
        if (code == 429) return null to LocaleController.getString(R.string.InuAiRateLimited)
        if (code !in 200..299) {
            val msg = runCatching { JSONObject(raw).getJSONObject("error").getString("message") }.getOrNull()
            return null to (msg ?: "HTTP $code")
        }
        val text = runCatching {
            JSONObject(raw).getJSONArray("candidates").getJSONObject(0)
                .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
        }.getOrNull()?.trim()
        return if (text.isNullOrEmpty()) null to LocaleController.getString(R.string.InuAiEmpty) else text to null
    }
}
