package desu.inugram.helpers.uploader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.TLRPC
import org.telegram.ui.LaunchActivity
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

// entiny: the uploader bot has no server, so the app answers in its chat through the bot api: buttons under each file sent to it, a settings panel on /start, and a photo sent to it becomes the default icon
object UploaderBotChat {
    private val prefs by lazy { desu.inugram.helpers.InuPrefs.of("inugram_uploader_chat") }
    private val worker = Executors.newSingleThreadExecutor()
    private val scheduled = AtomicBoolean(false)

    var spoiler: Boolean
        get() = prefs.getBoolean("spoiler", false)
        set(v) = prefs.edit().putBoolean("spoiler", v).apply()
    var fileButtons: Boolean
        get() = prefs.getBoolean("file_buttons", true)
        set(v) = prefs.edit().putBoolean("file_buttons", v).apply()
    var asDocument: Boolean
        get() = prefs.getBoolean("as_document", false)
        set(v) = prefs.edit().putBoolean("as_document", v).apply()
    private var offset: Long
        get() = prefs.getLong("offset", 0L)
        set(v) = prefs.edit().putLong("offset", v).apply()
    private var settingsMessage: Long
        get() = prefs.getLong("settings_msg", 0L)
        set(v) = prefs.edit().putLong("settings_msg", v).apply()

    private fun thumbFile() = File(ApplicationLoader.applicationContext.filesDir, "uploader_default_thumb.jpg")

    @JvmStatic
    fun defaultThumb(): ByteArray? = thumbFile().takeIf { it.isFile }?.let { runCatching { it.readBytes() }.getOrNull() }

    private fun s(res: Int) = LocaleController.getString(res)

    // ---- hooks

    fun onOutgoing(message: MessageObject, account: Int): Boolean {
        val owner = message.messageOwner ?: return false
        val text = owner.message.orEmpty().trim()
        if (owner.media == null || owner.media is TLRPC.TL_messageMediaEmpty || owner.media is TLRPC.TL_messageMediaWebPage) {
            if (text == "/start" || text == "/settings" || text.startsWith("/start ")) {
                worker.execute { sendSettings(account) }
                return true
            }
            return false
        }
        if (owner.media is TLRPC.TL_messageMediaPhoto || owner.media is TLRPC.TL_messageMediaDocument) {
            if (scheduled.compareAndSet(false, true)) worker.execute {
                Thread.sleep(1_500)
                scheduled.set(false)
                collect(account)
            }
            return true
        }
        return false
    }

    fun onTap(message: MessageObject, data: String): Boolean {
        val parts = data.split('|')
        when (parts.getOrNull(0)) {
            "f" -> {
                val entry = files().optJSONObject(parts.getOrNull(1) ?: return false) ?: run {
                    toast(s(R.string.InuBotFileGone)); return true
                }
                val link = "tgfile://" + entry.optString("id") + "/" + Uri.encode(entry.optString("name", "file"))
                val fragment = LaunchActivity.getSafeLastFragment() ?: return true
                fragment.presentFragment(desu.inugram.ui.settings.UploaderComposeActivity(link, message.dialogId, "bot"))
            }
            "s" -> {
                val account = message.currentAccount
                when (parts.getOrNull(1)) {
                    "spoiler" -> spoiler = !spoiler
                    "buttons" -> fileButtons = !fileButtons
                    "doc" -> asDocument = !asDocument
                    "see" -> { worker.execute { showThumb(account) }; return true }
                    "del" -> { thumbFile().delete(); toast(s(R.string.InuBotThumbDeleted)) }
                    else -> return true
                }
                worker.execute { refreshSettings(account) }
            }
            else -> return false
        }
        return true
    }

    @JvmStatic
    fun iconFor(data: String): Int {
        val parts = data.split('|')
        return when (parts.getOrNull(0)) {
            "f" -> if (parts.getOrNull(2) == "icon") R.drawable.msg_photos else R.drawable.msg_edit
            "s" -> when (parts.getOrNull(1)) {
                "see" -> R.drawable.msg_photos
                "del" -> R.drawable.msg_delete
                "spoiler" -> R.drawable.msg_spoiler
                "buttons" -> R.drawable.msg_edit
                "doc" -> R.drawable.msg_filled_data_files
                else -> 0
            }
            else -> 0
        }
    }

    // ---- files sent to the bot

    private fun files(): JSONObject = runCatching { JSONObject(prefs.getString("files", "{}") ?: "{}") }.getOrDefault(JSONObject())

    private fun remember(id: String, name: String): String {
        val all = files()
        val key = UUID.randomUUID().toString().replace("-", "").take(12)
        all.put(key, JSONObject().put("id", id).put("name", name).put("t", System.currentTimeMillis()))
        val keys = all.keys().asSequence().toList()
        if (keys.size > 60) keys.sortedBy { all.optJSONObject(it)?.optLong("t") ?: 0L }.take(keys.size - 60).forEach { all.remove(it) }
        prefs.edit().putString("files", all.toString()).apply()
        return key
    }

    // entiny: the bot sees the user's message under its own id, so the file is found again in the bot's update queue, which nothing else reads
    private fun collect(account: Int) {
        val me = UserConfig.getInstance(account).clientUserId
        val updates = call("getUpdates", mapOf("offset" to offset.toString(), "timeout" to "0", "allowed_updates" to "[\"message\"]"))
            ?.optJSONArray("result") ?: return
        var last = offset - 1
        for (i in 0 until updates.length()) {
            val u = updates.optJSONObject(i) ?: continue
            last = maxOf(last, u.optLong("update_id"))
            val m = u.optJSONObject("message") ?: continue
            if (m.optJSONObject("chat")?.optLong("id") != me) continue
            val photo = m.optJSONArray("photo")
            if (photo != null && photo.length() > 0) {
                saveThumb(account, photo.optJSONObject(photo.length() - 1)?.optString("file_id") ?: continue, m.optLong("message_id"))
                continue
            }
            val file = m.optJSONObject("document") ?: m.optJSONObject("video") ?: m.optJSONObject("audio") ?: continue
            if (!fileButtons) continue
            val name = file.optString("file_name").ifBlank { "file" }
            val key = remember(file.optString("file_id"), name)
            val size = file.optLong("file_size")
            val text = "📄 <b>" + android.text.Html.escapeHtml(name) + "</b>" + (if (size > 0) "\n" + AndroidUtilities.formatFileSize(size) else "")
            val markup = JSONObject().put("inline_keyboard", JSONArray().put(JSONArray()
                .put(button(s(R.string.InuBotRename), "f|$key|name"))
                .put(button(s(R.string.InuBotIcon), "f|$key|icon"))))
            call("sendMessage", mapOf("chat_id" to me.toString(), "text" to text, "parse_mode" to "HTML",
                "reply_to_message_id" to m.optLong("message_id").toString(), "allow_sending_without_reply" to "true",
                "reply_markup" to markup.toString()))
        }
        if (last >= offset) offset = last + 1
    }

    private fun button(text: String, data: String) = JSONObject().put("text", text).put("callback_data", data)

    // ---- default icon

    private fun saveThumb(account: Int, fileId: String, replyTo: Long) {
        val me = UserConfig.getInstance(account).clientUserId.toString()
        val path = call("getFile", mapOf("file_id" to fileId))?.optJSONObject("result")?.optString("file_path")
        val token = UploaderStore.botToken() ?: return
        val bytes = path?.let { p -> runCatching { URL("https://api.telegram.org/file/bot$token/$p").openStream().use { it.readBytes() } }.getOrNull() }
        val jpeg = bytes?.let { shrink(it) }
        val ok = jpeg != null && runCatching { thumbFile().writeBytes(jpeg) }.isSuccess
        call("sendMessage", mapOf("chat_id" to me, "text" to s(if (ok) R.string.InuBotThumbSaved else R.string.InuBotThumbFailed),
            "reply_to_message_id" to replyTo.toString(), "allow_sending_without_reply" to "true"))
    }

    // entiny: telegram takes a document icon only as a jpeg of at most 320 px and 200 kb
    private fun shrink(bytes: ByteArray): ByteArray? {
        val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val scale = minOf(1f, 320f / maxOf(src.width, src.height))
        val bmp = if (scale < 1f) Bitmap.createScaledBitmap(src, (src.width * scale).toInt().coerceAtLeast(1), (src.height * scale).toInt().coerceAtLeast(1), true) else src
        var quality = 90
        while (quality >= 40) {
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
            if (out.size() <= 190_000) return out.toByteArray()
            quality -= 10
        }
        return null
    }

    private fun showThumb(account: Int) {
        val me = UserConfig.getInstance(account).clientUserId.toString()
        val thumb = defaultThumb()
        if (thumb == null) {
            call("sendMessage", mapOf("chat_id" to me, "text" to s(R.string.InuBotThumbNone)))
            return
        }
        multipart("sendPhoto", mapOf("chat_id" to me, "caption" to s(R.string.InuBotThumbCaption)), "photo", "thumb.jpg", thumb)
    }

    // ---- settings panel

    private fun onOff(v: Boolean) = s(if (v) R.string.InuBotOn else R.string.InuBotOff)

    private fun settingsMarkup(): String {
        val rows = JSONArray()
        rows.put(JSONArray().put(button(s(R.string.InuBotThumbSee), "s|see")))
        rows.put(JSONArray().put(button(s(R.string.InuBotThumbDelete), "s|del")))
        rows.put(JSONArray().put(button(s(R.string.InuBotSpoiler) + ": " + onOff(spoiler), "s|spoiler")))
        rows.put(JSONArray().put(button(s(R.string.InuBotRenameOption) + ": " + onOff(fileButtons), "s|buttons")))
        rows.put(JSONArray().put(button(s(R.string.InuBotAsDocument) + ": " + onOff(asDocument), "s|doc")))
        return JSONObject().put("inline_keyboard", rows).toString()
    }

    private fun sendSettings(account: Int) {
        val me = UserConfig.getInstance(account).clientUserId.toString()
        val r = call("sendMessage", mapOf("chat_id" to me, "text" to s(R.string.InuBotSettingsText), "reply_markup" to settingsMarkup()))
        r?.optJSONObject("result")?.optLong("message_id")?.takeIf { it > 0 }?.let { settingsMessage = it }
    }

    private fun refreshSettings(account: Int) {
        val me = UserConfig.getInstance(account).clientUserId.toString()
        val id = settingsMessage
        val ok = id > 0 && call("editMessageReplyMarkup", mapOf("chat_id" to me, "message_id" to id.toString(), "reply_markup" to settingsMarkup()))?.optBoolean("ok") == true
        if (!ok) sendSettings(account)
    }

    // ---- bot api

    private fun call(method: String, params: Map<String, String>): JSONObject? {
        val token = UploaderStore.botToken() ?: return null
        return try {
            val conn = URL("https://api.telegram.org/bot$token/$method").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            val body = params.entries.joinToString("&") { URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8") }
            conn.outputStream.use { it.write(body.toByteArray()) }
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            conn.disconnect()
            JSONObject(text.ifEmpty { "{}" })
        } catch (e: Exception) {
            FileLog.e(e)
            null
        }
    }

    private fun multipart(method: String, params: Map<String, String>, field: String, fileName: String, bytes: ByteArray): JSONObject? {
        val token = UploaderStore.botToken() ?: return null
        val boundary = "----inu" + UUID.randomUUID().toString().replace("-", "")
        return try {
            val conn = URL("https://api.telegram.org/bot$token/$method").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            conn.outputStream.use { out ->
                for ((k, v) in params) {
                    out.write("--$boundary\r\nContent-Disposition: form-data; name=\"$k\"\r\n\r\n".toByteArray())
                    out.write(v.toByteArray())
                    out.write("\r\n".toByteArray())
                }
                out.write("--$boundary\r\nContent-Disposition: form-data; name=\"$field\"; filename=\"$fileName\"\r\nContent-Type: image/jpeg\r\n\r\n".toByteArray())
                out.write(bytes)
                out.write("\r\n--$boundary--\r\n".toByteArray())
            }
            val text = (if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            conn.disconnect()
            JSONObject(text.ifEmpty { "{}" })
        } catch (e: Exception) {
            FileLog.e(e)
            null
        }
    }

    private fun toast(text: String) = AndroidUtilities.runOnUIThread {
        val fragment = LaunchActivity.getSafeLastFragment() ?: return@runOnUIThread
        org.telegram.ui.Components.BulletinFactory.of(fragment).createSimpleBulletin(R.raw.info, text).show()
    }
}
