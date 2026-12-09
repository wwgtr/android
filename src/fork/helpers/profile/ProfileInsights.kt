package desu.inugram.helpers.profile

import android.graphics.Typeface
import android.util.TypedValue
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import desu.inugram.helpers.chat.MediaInsights
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLoader
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserObject
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BulletinFactory
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

// entiny: everything the server hands out about a user's pictures (every profile photo with its date, data center, sizes and video avatar, which one is personal or public) plus a phone guess from the files they sent; photos hidden by their privacy settings are never sent, so they cannot appear here
object ProfileInsights {
    private val stamp = SimpleDateFormat("yyyy-MM-dd  HH:mm", Locale.US)
    private fun date(sec: Int) = if (sec <= 0) "—" else stamp.format(Date(sec * 1000L))

    @JvmStatic
    fun show(fragment: BaseFragment, account: Int, userId: Long) {
        val context = fragment.parentActivity ?: return
        val controller = MessagesController.getInstance(account)
        val user = controller.getUser(userId) ?: return
        val input = controller.getInputUser(user) ?: return
        val progress = AlertDialog(context, AlertDialog.ALERT_TYPE_SPINNER)
        progress.showDelayed(200)

        var full: TLRPC.UserFull? = null
        var photos: List<TLRPC.Photo> = emptyList()
        var photoCount = 0
        val files = ArrayList<String>()
        val pending = AtomicInteger(3)
        val done = {
            if (pending.decrementAndGet() == 0) AndroidUtilities.runOnUIThread {
                progress.dismiss()
                render(fragment, user, full, photos, photoCount, files)
            }
        }
        val cm = ConnectionsManager.getInstance(account)
        cm.sendRequest(TLRPC.TL_users_getFullUser().apply { id = input }) { r, _ ->
            (r as? TLRPC.TL_users_userFull)?.let { res ->
                AndroidUtilities.runOnUIThread { controller.putUsers(res.users, false) }
                full = res.full_user
            }
            done()
        }
        cm.sendRequest(TLRPC.TL_photos_getUserPhotos().apply { user_id = input; offset = 0; max_id = 0; limit = 100 }) { r, _ ->
            (r as? TLRPC.photos_Photos)?.let { res ->
                photos = res.photos
                photoCount = if (res is TLRPC.TL_photos_photosSlice) res.count else res.photos.size
            }
            done()
        }
        // entiny: names of files they sent in the private chat say a lot about the phone (IMG_1234.HEIC versus IMG_20240101_120000.jpg)
        val search = TLRPC.TL_messages_search().apply {
            peer = controller.getInputPeer(userId)
            q = ""
            filter = TLRPC.TL_inputMessagesFilterDocument()
            from_id = controller.getInputPeer(userId)
            limit = 60
        }
        cm.sendRequest(search) { r, _ ->
            (r as? TLRPC.messages_Messages)?.messages?.forEach { m ->
                m.media?.document?.let { d -> FileLoader.getDocumentFileName(d)?.let { files.add(it) } }
            }
            done()
        }
    }

    // entiny: what UserFull and the user flags carry that the profile screen never lays out, all already sent by the server
    private fun accountDetails(user: TLRPC.User, full: TLRPC.UserFull?, sb: StringBuilder) {
        sb.append(LocaleController.getString(R.string.InuInsightsAccount)).append("\n")
        desu.inugram.helpers.chat.MessageDetails.signUp(user.id)?.let { sb.append("  ").append(LocaleController.getString(R.string.InuDetailsSignUp)).append(": ").append(it).append("\n") }
        (user.photo as? TLRPC.TL_userProfilePhoto)?.dc_id?.takeIf { it > 0 }?.let { sb.append("  ").append(LocaleController.getString(R.string.InuDetailsSenderDc)).append(": DC").append(it).append("\n") }
        user.lang_code?.takeIf { it.isNotEmpty() }?.let { sb.append("  ").append(LocaleController.getString(R.string.InuInsightsAppLang)).append(": ").append(it).append("\n") }
        val flags = ArrayList<String>()
        if (user.verified) flags.add(LocaleController.getString(R.string.InuInsightsFlagVerified))
        if (user.premium) flags.add(LocaleController.getString(R.string.InuInsightsFlagPremium))
        if (user.scam) flags.add(LocaleController.getString(R.string.InuInsightsFlagScam))
        if (user.fake) flags.add(LocaleController.getString(R.string.InuInsightsFlagFake))
        if (user.support) flags.add(LocaleController.getString(R.string.InuInsightsFlagSupport))
        if (user.bot) flags.add(LocaleController.getString(R.string.InuInsightsFlagBot))
        if (user.deleted) flags.add(LocaleController.getString(R.string.InuInsightsFlagDeleted))
        if (user.restricted) flags.add(LocaleController.getString(R.string.InuInsightsFlagRestricted))
        if (user.mutual_contact) flags.add(LocaleController.getString(R.string.InuInsightsFlagMutual))
        else if (user.contact) flags.add(LocaleController.getString(R.string.InuInsightsFlagContact))
        if (user.close_friend) flags.add(LocaleController.getString(R.string.InuInsightsFlagCloseFriend))
        if (user.stories_hidden) flags.add(LocaleController.getString(R.string.InuInsightsFlagStoriesHidden))
        if (flags.isNotEmpty()) sb.append("  ").append(flags.joinToString("  ·  ")).append("\n")
        if (user.bot) {
            val b = ArrayList<String>()
            if (user.bot_chat_history) b.add(LocaleController.getString(R.string.InuInsightsBotReadsAll))
            if (user.bot_attach_menu) b.add(LocaleController.getString(R.string.InuInsightsBotAttach))
            if (user.bot_active_users > 0) b.add(user.bot_active_users.toString() + " " + LocaleController.getString(R.string.InuInsightsBotUsers))
            if (user.send_paid_messages_stars > 0) b.add("⭐ " + user.send_paid_messages_stars)
            if (b.isNotEmpty()) sb.append("  ").append(b.joinToString("  ·  ")).append("\n")
        }
        if (full != null) {
            if (full.common_chats_count > 0) sb.append("  ").append(LocaleController.getString(R.string.InuInsightsCommonChats)).append(": ").append(full.common_chats_count).append("\n")
            if (full.blocked) sb.append("  ").append(LocaleController.getString(R.string.InuInsightsYouBlocked)).append("\n")
            val priv = ArrayList<String>()
            if (full.phone_calls_available) priv.add(LocaleController.getString(R.string.InuInsightsCalls))
            if (full.video_calls_available) priv.add(LocaleController.getString(R.string.InuInsightsVideoCalls))
            if (full.voice_messages_forbidden) priv.add(LocaleController.getString(R.string.InuInsightsNoVoice))
            if (full.read_dates_private) priv.add(LocaleController.getString(R.string.InuInsightsReadHidden))
            if (full.translations_disabled) priv.add(LocaleController.getString(R.string.InuInsightsNoTranslate))
            if (full.contact_require_premium) priv.add(LocaleController.getString(R.string.InuInsightsPremiumToWrite))
            if (full.has_scheduled) priv.add(LocaleController.getString(R.string.InuInsightsHasScheduled))
            if (full.ttl_period > 0) priv.add(LocaleController.getString(R.string.InuDetailsAutoDelete) + " " + (full.ttl_period / 86400) + "d")
            if (priv.isNotEmpty()) sb.append("  ").append(priv.joinToString("  ·  ")).append("\n")
            full.birthday?.let { b -> sb.append("  ").append(LocaleController.getString(R.string.InuInsightsBirthday)).append(": ").append(String.format(Locale.US, "%02d-%02d", b.day, b.month)).append(if (b.year != 0) "-" + b.year else "").append("\n") }
            if (full.personal_channel_id != 0L) sb.append("  ").append(LocaleController.getString(R.string.InuInsightsPersonalChannel)).append(": ").append(full.personal_channel_id).append("\n")
            full.business_location?.address?.takeIf { it.isNotEmpty() }?.let { sb.append("  ").append(LocaleController.getString(R.string.InuDetailsAddress)).append(": ").append(it).append("\n") }
            if (full.business_work_hours != null) sb.append("  ").append(LocaleController.getString(R.string.InuInsightsBusinessHours)).append("\n")
            if (full.stargifts_count > 0) sb.append("  ").append(LocaleController.getString(R.string.InuInsightsGifts)).append(": ").append(full.stargifts_count).append("\n")
            full.note?.text?.takeIf { it.isNotEmpty() }?.let { sb.append("  ").append(LocaleController.getString(R.string.InuInsightsNote)).append(": ").append(it).append("\n") }
            full.bot_info?.let { bi ->
                bi.commands?.size?.takeIf { it > 0 }?.let { sb.append("  ").append(LocaleController.getString(R.string.InuInsightsBotCommands)).append(": ").append(it).append("\n") }
            }
        }
        sb.append("\n")
    }

    private fun photoLine(p: TLRPC.Photo, tags: List<String>): String {
        val best = p.sizes?.maxByOrNull { it.w * it.h }
        val video = p.video_sizes?.filterIsInstance<TLRPC.TL_videoSize>()?.maxByOrNull { it.w * it.h }
        val emoji = p.video_sizes?.any { it is TLRPC.TL_videoSizeEmojiMarkup || it is TLRPC.TL_videoSizeStickerMarkup } == true
        val sb = StringBuilder()
        sb.append(date(p.date))
        if (tags.isNotEmpty()) sb.append("  [").append(tags.joinToString(", ")).append("]")
        sb.append("\n  id ").append(p.id).append("  ·  DC").append(p.dc_id)
        best?.let { sb.append("\n  ").append(it.w).append("×").append(it.h).append(if (it.size > 0) "  " + AndroidUtilities.formatFileSize(it.size.toLong()) else "") }
        video?.let { sb.append("\n  ").append(LocaleController.getString(R.string.InuInsightsVideoAvatar)).append(" ").append(it.w).append("×").append(it.h).append(if (it.size > 0) "  " + AndroidUtilities.formatFileSize(it.size.toLong()) else "").append(if (it.video_start_ts > 0) String.format(Locale.US, "  @%.1fs", it.video_start_ts) else "") }
        if (emoji) sb.append("\n  ").append(LocaleController.getString(R.string.InuInsightsEmojiAvatar))
        return sb.toString()
    }

    private fun render(fragment: BaseFragment, user: TLRPC.User, full: TLRPC.UserFull?, photos: List<TLRPC.Photo>, count: Int, files: List<String>) {
        val context = fragment.parentActivity ?: return
        val currentId = (user.photo as? TLRPC.TL_userProfilePhoto)?.photo_id ?: 0L
        val personal = full?.personal_photo
        val fallback = full?.fallback_photo
        val sb = StringBuilder()
        sb.append(UserObject.getUserName(user)).append("\n").append(user.id).append("\n\n")

        accountDetails(user, full, sb)

        sb.append(LocaleController.getString(R.string.InuInsightsPhotos)).append(": ").append(count).append("\n")
        (user.photo as? TLRPC.TL_userProfilePhoto)?.let { up ->
            sb.append(LocaleController.getString(R.string.InuInsightsCurrent)).append(": DC").append(up.dc_id)
            if (up.has_video) sb.append("  · ").append(LocaleController.getString(R.string.InuInsightsVideoAvatar))
            if (up.personal) sb.append("  · ").append(LocaleController.getString(R.string.InuInsightsPersonal))
            sb.append("\n")
        }
        personal?.let { sb.append("\n").append(LocaleController.getString(R.string.InuInsightsPersonalInfo)).append("\n").append(photoLine(it, listOf(LocaleController.getString(R.string.InuInsightsPersonal)))).append("\n") }
        fallback?.let { sb.append("\n").append(LocaleController.getString(R.string.InuInsightsPublicInfo)).append("\n").append(photoLine(it, listOf(LocaleController.getString(R.string.InuInsightsPublic)))).append("\n") }
        if (photos.isNotEmpty()) {
            sb.append("\n").append(LocaleController.getString(R.string.InuInsightsHistory)).append("\n")
            photos.forEachIndexed { i, p ->
                val tags = ArrayList<String>()
                if (p.id == currentId) tags.add(LocaleController.getString(R.string.InuInsightsCurrent))
                if (fallback != null && p.id == fallback.id) tags.add(LocaleController.getString(R.string.InuInsightsPublic))
                sb.append(i + 1).append(". ").append(photoLine(p, tags)).append("\n")
            }
        }
        if (count > photos.size && photos.isNotEmpty()) sb.append("…\n")
        if (count == 0 && currentId == 0L && fallback == null) sb.append(LocaleController.getString(R.string.InuInsightsNoPhotos)).append("\n")

        sb.append("\n").append(LocaleController.getString(R.string.InuInsightsDevice)).append(": ")
        val guesses = files.mapNotNull { MediaInsights.fromName(it) }
        if (guesses.isEmpty()) {
            sb.append(LocaleController.getString(R.string.InuInsightsDeviceUnknown))
        } else {
            val ios = guesses.count { it.os == MediaInsights.Os.IOS }
            val android = guesses.size - ios
            val label = LocaleController.getString(if (ios > android) R.string.InuDetailsOsIos else R.string.InuDetailsOsAndroid)
            sb.append(label).append("  (").append(maxOf(ios, android)).append("/").append(guesses.size).append(")")
            guesses.take(4).forEach { sb.append("\n  ").append(it.reason) }
        }
        sb.append("\n").append(LocaleController.getString(R.string.InuInsightsDeviceNote))

        val text = sb.toString()
        val view = TextView(context).apply {
            setText(text)
            setTextIsSelectable(true)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
            typeface = Typeface.MONOSPACE
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack, fragment.resourceProvider))
            setPadding(AndroidUtilities.dp(22f), AndroidUtilities.dp(6f), AndroidUtilities.dp(22f), AndroidUtilities.dp(6f))
        }
        val scroll = ScrollView(context).apply { addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)) }
        AlertDialog.Builder(context, fragment.resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuInsightsTitle))
            .setView(scroll)
            .setPositiveButton(LocaleController.getString(R.string.OK), null)
            .setNeutralButton(LocaleController.getString(R.string.InuDetailsCopyAll)) { _, _ ->
                AndroidUtilities.addToClipboard(text)
                BulletinFactory.of(fragment).createCopyBulletin(LocaleController.getString(R.string.InuWarpCopied)).show()
            }
            .show()
    }
}
