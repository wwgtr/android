package desu.inugram.helpers.identity

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import desu.inugram.helpers.badges.BadgeRegistry
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.SharedConfig
import org.telegram.tgnet.TLRPC

// entiny: the owner id, labels and channels come from the native library, so a resource or smali edit cannot swap them
object DevIdentity {
    private const val TEXT_DEV_AR = 0
    private const val TEXT_DEV_EN = 1
    private const val TEXT_UPDATES = 2
    private const val TEXT_FONTS = 3
    private const val TEXT_UPDATES_AR = 4
    private const val TEXT_UPDATES_EN = 5
    private const val TEXT_FONTS_AR = 6
    private const val TEXT_FONTS_EN = 7
    private const val GOLD = 0xFFE0A100.toInt()
    private const val BADGE_EMOJI = 5260594734346313076L

    // entiny: icons the badge used before; kept so an old mark is still recognized and replaced after the icon changes
    private val PAST_BADGE_EMOJIS = setOf(5260594734346313076L)

    @JvmStatic
    private external fun nativeDev(): Long

    @JvmStatic
    private external fun nativeText(which: Int): String?

    private val texts = HashMap<Int, String>()

    @Volatile
    private var cachedDev = 0L

    val devId: Long
        get() {
            if (cachedDev == 0L) cachedDev = try { nativeDev() } catch (e: Throwable) { 0L }
            return cachedDev
        }

    private fun text(which: Int): String = texts.getOrPut(which) {
        try { nativeText(which).orEmpty() } catch (e: Throwable) { FileLog.e(e); "" }
    }.also { if (it.isEmpty()) texts.remove(which) }

    private fun localized(ar: Int, en: Int): String = if (LocaleController.isRTL) text(ar) else text(en)

    fun devLabel(): String = localized(TEXT_DEV_AR, TEXT_DEV_EN)

    fun updatesChannel(): String = text(TEXT_UPDATES)

    fun fontsChannel(): String = text(TEXT_FONTS)

    fun updatesLabel(): String = localized(TEXT_UPDATES_AR, TEXT_UPDATES_EN)

    fun fontsLabel(): String = localized(TEXT_FONTS_AR, TEXT_FONTS_EN)

    @JvmStatic
    fun isDev(userId: Long): Boolean = userId != 0L && userId == devId

    // entiny: telegram's own verified check on the owner and his channels is drawn only on a device where the owner is signed in; everyone else keeps the developer badge, since the official check would tell them telegram verified him
    @JvmStatic
    fun ownerHere(): Boolean {
        for (a in 0 until org.telegram.messenger.UserConfig.MAX_ACCOUNT_COUNT) {
            val config = org.telegram.messenger.UserConfig.getInstance(a)
            if (config.isClientActivated && isDev(config.clientUserId)) return true
        }
        return false
    }

    @JvmStatic
    fun ownerVerifiedHere(): Boolean = desu.inugram.InuConfig.OWNER_VERIFIED_BADGE.value && ownerHere()

    private fun channelLabel(username: String?): String? {
        if (username.isNullOrEmpty()) return null
        return when {
            username.equals(updatesChannel(), ignoreCase = true) -> updatesLabel()
            username.equals(fontsChannel(), ignoreCase = true) -> fontsLabel()
            else -> null
        }
    }

    private fun chatUsername(chat: TLRPC.Chat): String? =
        chat.username?.takeIf { it.isNotEmpty() } ?: chat.usernames?.firstOrNull { it.active }?.username

    private fun badge(label: String): BadgeRegistry.Badge =
        BadgeRegistry.Badge("own", mapOf("ar" to label, "en" to label), mapOf("ar" to label, "en" to label), "", BADGE_EMOJI)

    // entiny: consulted before the downloaded manifest, so the owner and the two channels always carry this build's badge
    @JvmStatic
    fun badgeForUser(user: TLRPC.User?): BadgeRegistry.Badge? {
        if (user == null || !isDev(user.id) || !desu.inugram.InuConfig.DEV_BADGE_ICON.value) return null
        return badge(devLabel()).takeIf { devLabel().isNotEmpty() }
    }

    // entiny: channel ids are learned from chat objects as they pass through, so an id lookup never has to reach MessagesController
    private val channelLabels = java.util.concurrent.ConcurrentHashMap<Long, String>()

    @JvmStatic
    fun badgeForChat(chat: TLRPC.Chat?): BadgeRegistry.Badge? {
        if (chat == null) return null
        val label = channelLabel(chatUsername(chat))?.takeIf { it.isNotEmpty() } ?: return null
        channelLabels[chat.id] = label
        return badge(label)
    }

    @JvmStatic
    fun badgeForId(rawId: Long): BadgeRegistry.Badge? {
        if (rawId == 0L) return null
        if (rawId > 0 && isDev(rawId)) return if (desu.inugram.InuConfig.DEV_BADGE_ICON.value) badge(devLabel()).takeIf { devLabel().isNotEmpty() } else null
        var id = kotlin.math.abs(rawId)
        if (id > 1_000_000_000_000L) id -= 1_000_000_000_000L
        // entiny: never call MessagesController.getInstance here, it runs inside the controller's constructor and recursed until the stack overflowed
        return channelLabels[id]?.let { badge(it) }
    }

    // entiny: shown where telegram puts an admin title, so the owner reads "developer of this build" in every group
    @JvmStatic
    fun devTag(userId: Long): String? = if (isDev(userId)) devLabel().takeIf { it.isNotEmpty() } else null

    @JvmStatic
    fun decorateStatus(user: TLRPC.User?, status: String?): String? {
        if (user == null || !isDev(user.id)) return status
        // entiny: the owner's profile reads name, then @username · ID, then the status, all under the centred avatar
        val parts = ArrayList<String>(3)
        org.telegram.messenger.UserObject.getPublicUsername(user)?.takeIf { it.isNotEmpty() }?.let { parts.add("@$it") }
        parts.add("ID ${user.id}")
        if (!status.isNullOrEmpty()) parts.add(status)
        return parts.joinToString(" · ")
    }

    @JvmStatic
    fun isOwnIcon(emojiId: Long): Boolean = emojiId == BADGE_EMOJI || emojiId in PAST_BADGE_EMOJIS

    @JvmStatic
    fun tintName(paint: TextPaint, message: MessageObject?) {
        if (message == null || message.isOutOwner) return
        if (isDev(message.fromChatId)) paint.color = GOLD
    }

    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = GOLD
    }
    private val rect = RectF()

    @JvmStatic
    fun drawEdge(canvas: Canvas, message: MessageObject?, left: Int, top: Int, right: Int, bottom: Int) {
        if (message == null || message.isOutOwner || message.dialogId >= 0 || !isDev(message.fromChatId)) return
        val w = AndroidUtilities.dp(1.5f).toFloat()
        edge.strokeWidth = w
        rect.set(left + AndroidUtilities.dp(6f) + w, top + w, right - w, bottom - w)
        val radius = AndroidUtilities.dp(SharedConfig.bubbleRadius.toFloat()).toFloat()
        canvas.drawRoundRect(rect, radius, radius, edge)
    }
}
