package desu.inugram.helpers.uploader

import org.json.JSONObject
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.tgnet.TLRPC
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.LaunchActivity

// entiny: the worker answers a video link with a cover and buttons whose data is w|request|choice|playlist; the app handles the taps itself since the bot has no server
object UploaderButtons {
    private class Tap(val request: String, val choice: String, val playlist: Boolean)

    private fun parse(data: ByteArray?): Tap? {
        if (data == null || data.size < 4) return null
        val parts = String(data, Charsets.UTF_8).split('|')
        if (parts.size < 3 || parts[0] != "w" || parts[1].length != 12) return null
        return Tap(parts[1], parts[2], parts.getOrNull(3) == "1")
    }

    private fun chatData(data: ByteArray?): String? {
        val text = data?.toString(Charsets.UTF_8) ?: return null
        return text.takeIf { it.startsWith("f|") || it.startsWith("s|") }
    }

    private fun fromUploaderBot(message: MessageObject?): Boolean {
        val botId = UploaderStore.botId()
        return message != null && botId != 0L && message.dialogId == botId
    }

    @JvmStatic
    fun iconFor(message: MessageObject?, data: ByteArray?): Int {
        if (!fromUploaderBot(message)) return 0
        chatData(data)?.let { return UploaderBotChat.iconFor(it) }
        val tap = parse(data) ?: return 0
        val c = tap.choice
        return when {
            c.startsWith("v") -> if ((c.drop(1).toIntOrNull() ?: 0) >= 720) R.drawable.menu_quality_hd else R.drawable.menu_quality_sd
            c == "best" -> R.drawable.msg_filehq
            c == "mp3" || c == "m4a" || c == "flac" || c == "opus" -> R.drawable.msg_filled_data_music
            c == "voice" -> R.drawable.msg_filled_data_voice
            c == "afile" -> R.drawable.msg_filled_data_files
            c == "thumb" -> R.drawable.msg_filled_data_photos
            c == "subs" -> R.drawable.msg_stories_caption
            c == "cancel" -> R.drawable.msg_cancel
            else -> 0
        }
    }

    @JvmStatic
    fun onCallback(message: MessageObject?, data: ByteArray?): Boolean {
        if (!fromUploaderBot(message)) return false
        chatData(data)?.let { return UploaderBotChat.onTap(message ?: return false, it) }
        val tap = parse(data) ?: return false
        val msg = message ?: return false
        if (tap.choice == "cancel") {
            UploaderHelper.cancel(tap.request) { ok ->
                bulletin(LocaleController.getString(if (ok) R.string.InuUploaderCancelled else R.string.InuUploaderCancelFailed), ok)
            }
            return true
        }
        val stored = UploaderStore.requests().firstOrNull { it.id == tap.request }
        val url = stored?.url ?: linkOf(msg)
        if (url == null) {
            bulletin(LocaleController.getString(R.string.InuUploaderButtonNoLink), false)
            return true
        }
        val opts = runCatching { JSONObject(stored?.opts ?: "{}") }.getOrDefault(JSONObject())
        if (tap.playlist) opts.put("playlist", true)
        if (UploaderStore.ytSponsor) opts.put("sponsor", true)
        if (UploaderStore.ytSubs) opts.put("subs", true)
        val mode = when (tap.choice) {
            "voice" -> "voice"
            "afile", "subs" -> "document"
            "mp3", "m4a", "flac", "opus" -> "audio"
            else -> "auto"
        }
        val name = UploaderStore.nameTemplate.ifBlank { null }
        UploaderHelper.upload(msg.currentAccount, url, stored?.target ?: msg.dialogId, stored?.targetTitle ?: "bot",
            UploaderHelper.Options(name, null, mode, tap.choice, "download", opts)) { ok, error ->
            if (ok) bulletin(LocaleController.getString(R.string.InuUploaderQueued), true)
            else bulletin(LocaleController.formatString(R.string.InuUploaderError, error ?: "?"), false)
        }
        return true
    }

    private fun linkOf(message: MessageObject): String? {
        val owner = message.messageOwner ?: return null
        owner.entities?.forEach { e -> if (e is TLRPC.TL_messageEntityTextUrl && !e.url.isNullOrBlank()) return e.url }
        return Regex("https?://\\S+").find(owner.message.orEmpty())?.value
    }

    private fun bulletin(text: String, ok: Boolean) = AndroidUtilities.runOnUIThread {
        val fragment = LaunchActivity.getSafeLastFragment() ?: return@runOnUIThread
        val b = BulletinFactory.of(fragment)
        (if (ok) b.createSimpleBulletin(R.raw.forward, text) else b.createErrorBulletin(text)).show()
    }
}
