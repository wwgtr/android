package desu.inugram.helpers.notify

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import desu.inugram.InuConfig
import org.telegram.messenger.ChatObject
import org.telegram.messenger.DialogObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.UserConfig
import org.telegram.ui.ActionBar.Theme

// entiny: colours, highlighted mentions and ringed avatars for system notifications; with the switch off every call returns telegram's own value
object NotifyStyleHelper {
    val PALETTE = intArrayOf(0xFF2AA3EF.toInt(), 0xFF3FB950.toInt(), 0xFFE5A50A.toInt(), 0xFFE5534B.toInt(), 0xFFA371F7.toInt(), 0xFFEC6CB9.toInt(), 0xFF1ABC9C.toInt(), 0xFF6E7681.toInt())

    private fun enabled() = InuConfig.NOTIFY_STYLE.value

    fun chatColors(): Map<Long, Int> = InuConfig.NOTIFY_CHAT_COLORS.value.mapNotNull { raw ->
        val parts = raw.split(':')
        val id = parts.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
        val color = parts.getOrNull(1)?.toIntOrNull() ?: return@mapNotNull null
        id to color
    }.toMap()

    fun setChatColor(dialogId: Long, color: Int?) {
        val next = InuConfig.NOTIFY_CHAT_COLORS.value.filterTo(HashSet()) { !it.startsWith("$dialogId:") }
        if (color != null) next.add("$dialogId:$color")
        InuConfig.NOTIFY_CHAT_COLORS.value = next
    }

    private fun typeColor(dialogId: Long): Int {
        if (InuConfig.NOTIFY_THEME_COLORS.value) return Theme.getColor(Theme.key_featuredStickers_addButton)
        if (DialogObject.isUserDialog(dialogId) || dialogId == 0L) return PALETTE[InuConfig.NOTIFY_COLOR_PRIVATE.value.coerceIn(0, PALETTE.size - 1)]
        val chat = MessagesController.getInstance(UserConfig.selectedAccount).getChat(-dialogId)
        val index = if (chat != null && ChatObject.isChannelAndNotMegaGroup(chat)) InuConfig.NOTIFY_COLOR_CHANNEL.value else InuConfig.NOTIFY_COLOR_GROUP.value
        return PALETTE[index.coerceIn(0, PALETTE.size - 1)]
    }

    @JvmStatic
    fun color(dialogId: Long, fallback: Int): Int {
        if (!enabled()) return fallback
        return chatColors()[dialogId] ?: typeColor(dialogId)
    }

    // entiny: your name and @username in a message are bold and coloured so a mention stands out in the shade
    @JvmStatic
    fun format(account: Int, dialogId: Long, text: String?): CharSequence? {
        if (desu.inugram.helpers.identity.BanGate.anyBanned()) return desu.inugram.helpers.identity.BanGate.notificationText()
        if (!enabled() || !InuConfig.NOTIFY_HIGHLIGHT.value || text.isNullOrEmpty()) return text
        val me = UserConfig.getInstance(account).currentUser ?: return text
        val needles = listOfNotNull(me.username?.takeIf { it.isNotEmpty() }?.let { "@$it" }, me.first_name?.takeIf { it.length >= 2 })
        if (needles.isEmpty()) return text
        val out = SpannableStringBuilder(text)
        val accent = color(dialogId, 0xFF2AA3EF.toInt())
        val lower = text.lowercase()
        for (needle in needles) {
            var from = 0
            val n = needle.lowercase()
            while (true) {
                val at = lower.indexOf(n, from)
                if (at < 0) break
                out.setSpan(StyleSpan(android.graphics.Typeface.BOLD), at, at + n.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                out.setSpan(ForegroundColorSpan(accent), at, at + n.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                from = at + n.length
            }
        }
        return out
    }

    // entiny: a coloured ring around the sender's round avatar, gold for the developer of this build
    @JvmStatic
    fun decorateAvatar(dialogId: Long, senderId: Long, source: Bitmap?): Bitmap? {
        if (source == null || !enabled() || !InuConfig.NOTIFY_AVATAR_RING.value) return source
        return try {
            val size = minOf(source.width, source.height)
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val soft = if (source.config == Bitmap.Config.HARDWARE) source.copy(Bitmap.Config.ARGB_8888, false) else source
            val inset = size * 0.09f
            canvas.save()
            canvas.scale((size - inset * 2) / size, (size - inset * 2) / size, size / 2f, size / 2f)
            canvas.drawBitmap(soft, null, android.graphics.RectF(0f, 0f, size.toFloat(), size.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            canvas.restore()
            val dev = desu.inugram.helpers.identity.DevIdentity.isDev(senderId)
            val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = inset * 0.7f
                color = if (dev) 0xFFF2C14E.toInt() else color(dialogId, 0xFF2AA3EF.toInt())
            }
            canvas.drawCircle(size / 2f, size / 2f, size / 2f - ring.strokeWidth / 2f, ring)
            out
        } catch (_: Throwable) {
            source
        }
    }
}
