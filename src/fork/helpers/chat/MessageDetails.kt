package desu.inugram.helpers.chat

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ChatObject
import org.telegram.messenger.DialogObject
import org.telegram.messenger.FileLoader
import org.telegram.messenger.LanguageDetector
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.R
import org.telegram.messenger.UserObject
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BulletinFactory
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// entiny: one tidy sheet with everything the client knows about a message: ids, people, dates, counters, text stats and the full media record
object MessageDetails {
    private class Section(val title: String) {
        val rows = ArrayList<Pair<String, String>>()
        fun add(key: Int, value: Any?) {
            val v = value?.toString()?.trim().orEmpty()
            if (v.isNotEmpty() && v != "0") rows.add(LocaleController.getString(key) to v)
        }
        fun flag(key: Int, on: Boolean) {
            if (on) rows.add(LocaleController.getString(key) to LocaleController.getString(R.string.InuDetailsYes))
        }
    }

    private val stamp = SimpleDateFormat("yyyy-MM-dd  HH:mm:ss", Locale.US)
    private fun date(sec: Int): String? = if (sec <= 0) null else stamp.format(Date(sec * 1000L))

    private fun peerLabel(fragment: BaseFragment, id: Long): String? {
        if (id == 0L) return null
        val mc = fragment.messagesController
        return if (id > 0) {
            val u = mc.getUser(id) ?: return id.toString()
            val name = UserObject.getUserName(u)
            val un = UserObject.getPublicUsername(u)?.let { " @$it" }.orEmpty()
            "$name$un\n$id"
        } else {
            val c = mc.getChat(-id) ?: return id.toString()
            val un = ChatObject.getPublicUsername(c)?.let { " @$it" }.orEmpty()
            "${c.title}$un\n$id"
        }
    }

    private fun chatType(fragment: BaseFragment, dialogId: Long): String {
        if (DialogObject.isEncryptedDialog(dialogId)) return LocaleController.getString(R.string.InuDetailsSecret)
        if (dialogId > 0) {
            val u = fragment.messagesController.getUser(dialogId)
            return LocaleController.getString(if (u?.bot == true) R.string.InuDetailsBot else R.string.InuDetailsPrivate)
        }
        val c = fragment.messagesController.getChat(-dialogId)
        return LocaleController.getString(
            when {
                c == null -> R.string.InuDetailsGroup
                ChatObject.isChannelAndNotMegaGroup(c) -> R.string.InuDetailsChannel
                c.forum -> R.string.InuDetailsForum
                ChatObject.isChannel(c) -> R.string.InuDetailsSupergroup
                else -> R.string.InuDetailsGroup
            }
        )
    }

    private fun duration(sec: Double): String? {
        if (sec <= 0) return null
        val t = sec.toLong()
        val base = if (t >= 3600) String.format(Locale.US, "%d:%02d:%02d", t / 3600, t % 3600 / 60, t % 60) else String.format(Locale.US, "%d:%02d", t / 60, t % 60)
        return "$base  (" + String.format(Locale.US, "%.2f", sec) + "s)"
    }

    private fun build(fragment: BaseFragment, msg: MessageObject): ArrayList<Section> {
        val owner = msg.messageOwner
        val out = ArrayList<Section>()
        val dialogId = msg.dialogId

        val general = Section(LocaleController.getString(R.string.InuDetailsGeneral))
        general.add(R.string.InuDetailsMessageId, msg.id)
        general.add(R.string.InuDetailsChat, peerLabel(fragment, dialogId))
        general.add(R.string.InuDetailsChatType, chatType(fragment, dialogId))
        general.add(R.string.InuDetailsSender, peerLabel(fragment, msg.fromChatId))
        owner.post_author?.let { general.add(R.string.InuDetailsAuthor, it) }
        owner.from_rank?.let { general.add(R.string.InuDetailsRank, it) }
        if (owner.via_bot_id != 0L) general.add(R.string.InuDetailsViaBot, peerLabel(fragment, owner.via_bot_id))
        general.add(R.string.InuDetailsSent, date(owner.date))
        if (!owner.edit_hide) general.add(R.string.InuDetailsEdited, date(owner.edit_date))
        if (owner.ttl_period > 0) general.add(R.string.InuDetailsAutoDelete, date(owner.date + owner.ttl_period))
        general.add(R.string.InuDetailsDirection, LocaleController.getString(if (msg.isOut) R.string.InuDetailsOutgoing else R.string.InuDetailsIncoming))
        if (owner.grouped_id != 0L) general.add(R.string.InuDetailsAlbum, owner.grouped_id)
        if (owner.effect != 0L) general.add(R.string.InuDetailsEffect, owner.effect)
        general.flag(R.string.InuDetailsPinned, owner.pinned)
        general.flag(R.string.InuDetailsSilent, owner.silent)
        general.flag(R.string.InuDetailsScheduled, owner.from_scheduled)
        general.flag(R.string.InuDetailsNoForwards, owner.noforwards)
        general.flag(R.string.InuDetailsOffline, owner.offline)
        if (owner.paid_message_stars > 0) general.add(R.string.InuDetailsPaidStars, owner.paid_message_stars)
        out.add(general)

        val stats = Section(LocaleController.getString(R.string.InuDetailsCounters))
        stats.add(R.string.InuDetailsViews, owner.views)
        stats.add(R.string.InuDetailsForwards, owner.forwards)
        owner.replies?.let { stats.add(if (it.comments) R.string.InuDetailsComments else R.string.InuDetailsReplies, it.replies) }
        owner.reactions?.results?.takeIf { it.isNotEmpty() }?.let { list ->
            val text = list.joinToString("   ") { rc ->
                val r = when (val re = rc.reaction) {
                    is TLRPC.TL_reactionEmoji -> re.emoticon
                    is TLRPC.TL_reactionCustomEmoji -> "#" + re.document_id
                    is TLRPC.TL_reactionPaid -> LocaleController.getString(R.string.InuDetailsStars)
                    else -> "?"
                }
                "$r ${rc.count}"
            }
            stats.add(R.string.InuDetailsReactions, text)
            stats.add(R.string.InuDetailsReactionsTotal, list.sumOf { it.count })
        }
        if (stats.rows.isNotEmpty()) out.add(stats)

        owner.fwd_from?.let { f ->
            val fwd = Section(LocaleController.getString(R.string.InuDetailsForwarded))
            fwd.add(R.string.InuDetailsOrigin, f.from_id?.let { peerLabel(fragment, MessageObject.getPeerId(it)) } ?: f.from_name)
            f.post_author?.let { fwd.add(R.string.InuDetailsAuthor, it) }
            fwd.add(R.string.InuDetailsOriginalDate, date(f.date))
            fwd.add(R.string.InuDetailsOriginalPost, f.channel_post)
            f.saved_from_peer?.let { fwd.add(R.string.InuDetailsSavedFrom, peerLabel(fragment, MessageObject.getPeerId(it))) }
            fwd.add(R.string.InuDetailsSavedDate, date(f.saved_date))
            fwd.flag(R.string.InuDetailsImported, f.imported)
            out.add(fwd)
        }

        owner.reply_to?.let { r ->
            val reply = Section(LocaleController.getString(R.string.InuDetailsReply))
            reply.add(R.string.InuDetailsReplyTo, r.reply_to_msg_id)
            r.reply_to_peer_id?.let { reply.add(R.string.InuDetailsReplyChat, peerLabel(fragment, MessageObject.getPeerId(it))) }
            if (r.forum_topic) reply.add(R.string.InuDetailsTopic, if (r.reply_to_top_id != 0) r.reply_to_top_id else r.reply_to_msg_id)
            r.quote_text?.let { reply.add(R.string.InuDetailsQuote, it) }
            if (r.story_id != 0) reply.add(R.string.InuDetailsStory, r.story_id)
            if (reply.rows.isNotEmpty()) out.add(reply)
        }

        val text = owner.message.orEmpty()
        if (text.isNotBlank()) {
            val t = Section(LocaleController.getString(R.string.InuDetailsText))
            t.add(R.string.InuDetailsChars, text.codePointCount(0, text.length))
            t.add(R.string.InuDetailsWords, text.trim().split(Regex("\\s+")).count { it.isNotEmpty() })
            t.add(R.string.InuDetailsLines, text.lines().size)
            t.add(R.string.InuDetailsEntities, owner.entities?.size ?: 0)
            t.add(R.string.InuDetailsLinks, MessageTools.links(msg).size)
            t.add(R.string.InuDetailsUtf8, AndroidUtilities.formatFileSize(text.toByteArray().size.toLong()))
            out.add(t)
        }

        media(fragment, msg)?.let { out.add(it) }
        return out
    }

    private fun media(fragment: BaseFragment, msg: MessageObject): Section? {
        val owner = msg.messageOwner
        val m = owner.media ?: return null
        if (m is TLRPC.TL_messageMediaEmpty) return null
        val s = Section(LocaleController.getString(R.string.InuDetailsMedia))
        s.add(R.string.InuDetailsMediaType, m.javaClass.simpleName.removePrefix("TL_messageMedia").ifEmpty { "?" })
        s.flag(R.string.InuDetailsSpoiler, m.spoiler)
        if (m.ttl_seconds > 0) s.add(R.string.InuDetailsSelfDestruct, m.ttl_seconds.toString() + "s")

        val doc = m.document ?: m.webpage?.document
        val photo = m.photo ?: m.webpage?.photo
        if (doc != null) {
            s.add(R.string.InuDetailsFileName, FileLoader.getDocumentFileName(doc))
            s.add(R.string.InuDetailsSize, if (doc.size > 0) AndroidUtilities.formatFileSize(doc.size) + "  (" + doc.size + " B)" else null)
            s.add(R.string.InuDetailsMime, doc.mime_type)
            for (a in doc.attributes.orEmpty()) {
                when (a) {
                    is TLRPC.TL_documentAttributeVideo -> {
                        s.add(R.string.InuDetailsResolution, "${a.w} × ${a.h}")
                        s.add(R.string.InuDetailsDuration, duration(a.duration))
                        a.video_codec?.let { s.add(R.string.InuDetailsCodec, it) }
                        if (a.duration > 0 && doc.size > 0) s.add(R.string.InuDetailsBitrate, String.format(Locale.US, "%.0f kbps", doc.size * 8 / a.duration / 1000))
                        s.flag(R.string.InuDetailsRound, a.round_message)
                        s.flag(R.string.InuDetailsStreaming, a.supports_streaming)
                        s.flag(R.string.InuDetailsNoSound, a.nosound)
                    }
                    is TLRPC.TL_documentAttributeAudio -> {
                        s.add(R.string.InuDetailsDuration, duration(a.duration))
                        a.title?.let { s.add(R.string.InuDetailsTitle, it) }
                        a.performer?.let { s.add(R.string.InuDetailsPerformer, it) }
                        if (a.duration > 0 && doc.size > 0) s.add(R.string.InuDetailsBitrate, String.format(Locale.US, "%.0f kbps", doc.size * 8 / a.duration / 1000))
                        s.flag(R.string.InuDetailsVoice, a.voice)
                    }
                    is TLRPC.TL_documentAttributeImageSize -> s.add(R.string.InuDetailsResolution, "${a.w} × ${a.h}")
                    is TLRPC.TL_documentAttributeSticker -> {
                        s.add(R.string.InuDetailsEmoji, a.alt)
                        when (val set = a.stickerset) {
                            is TLRPC.TL_inputStickerSetShortName -> s.add(R.string.InuDetailsStickerSet, set.short_name)
                            is TLRPC.TL_inputStickerSetID -> s.add(R.string.InuDetailsStickerSet, set.id)
                            else -> {}
                        }
                        s.flag(R.string.InuDetailsMask, a.mask)
                    }
                    is TLRPC.TL_documentAttributeCustomEmoji -> s.add(R.string.InuDetailsEmoji, a.alt)
                    is TLRPC.TL_documentAttributeAnimated -> s.flag(R.string.InuDetailsAnimated, true)
                    else -> {}
                }
            }
            s.add(R.string.InuDetailsDocumentId, doc.id)
            s.add(R.string.InuDetailsDc, doc.dc_id)
            s.add(R.string.InuDetailsUploaded, date(doc.date))
            s.add(R.string.InuDetailsThumbs, doc.thumbs?.size ?: 0)
        } else if (photo != null) {
            val best = photo.sizes?.maxByOrNull { it.w * it.h }
            best?.let {
                s.add(R.string.InuDetailsResolution, "${it.w} × ${it.h}")
                if (it.size > 0) s.add(R.string.InuDetailsSize, AndroidUtilities.formatFileSize(it.size.toLong()) + "  (" + it.size + " B)")
            }
            s.add(R.string.InuDetailsVariants, photo.sizes?.joinToString("  ") { "${it.type}:${it.w}×${it.h}" })
            s.add(R.string.InuDetailsPhotoId, photo.id)
            s.add(R.string.InuDetailsDc, photo.dc_id)
            s.add(R.string.InuDetailsUploaded, date(photo.date))
        }
        m.webpage?.let { w ->
            s.add(R.string.InuDetailsUrl, w.url)
            s.add(R.string.InuDetailsSite, w.site_name)
            s.add(R.string.InuDetailsTitle, w.title)
            s.add(R.string.InuDetailsAuthor, w.author)
        }
        m.geo?.let { g ->
            if (g is TLRPC.TL_geoPoint) s.add(R.string.InuDetailsLocation, String.format(Locale.US, "%.6f, %.6f", g.lat, g._long))
            s.add(R.string.InuDetailsTitle, m.title)
            s.add(R.string.InuDetailsAddress, m.address)
        }
        if (m is TLRPC.TL_messageMediaContact) {
            s.add(R.string.InuDetailsContactName, listOfNotNull(m.first_name, m.last_name).joinToString(" "))
            s.add(R.string.InuDetailsPhone, m.phone_number)
            if (m.user_id != 0L) s.add(R.string.InuDetailsSender, m.user_id)
        }
        if (doc != null || photo != null) {
            val file = runCatching { FileLoader.getInstance(fragment.currentAccount).getPathToMessage(owner) }.getOrNull()
            if (file != null && file.exists()) s.add(R.string.InuDetailsLocalPath, file.absolutePath)
            else if (!TextUtils.isEmpty(owner.attachPath) && java.io.File(owner.attachPath).exists()) s.add(R.string.InuDetailsLocalPath, owner.attachPath)
            else s.add(R.string.InuDetailsLocalPath, LocaleController.getString(R.string.InuDetailsNotDownloaded))
        }
        return s
    }

    fun show(fragment: BaseFragment, msg: MessageObject) {
        val ctx = fragment.parentActivity ?: return
        val sections = build(fragment, msg)
        val rp = fragment.resourceProvider
        val column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(AndroidUtilities.dp(16f), AndroidUtilities.dp(4f), AndroidUtilities.dp(16f), AndroidUtilities.dp(8f))
        }
        val textSection = sections.firstOrNull { it.title == LocaleController.getString(R.string.InuDetailsText) }
        var languageView: TextView? = null
        for (sec in sections) {
            column.addView(header(ctx, sec.title, rp))
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply {
                    cornerRadius = AndroidUtilities.dp(12f).toFloat()
                    setColor(Theme.multAlpha(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, rp), 0.08f))
                }
                setPadding(AndroidUtilities.dp(12f), AndroidUtilities.dp(6f), AndroidUtilities.dp(12f), AndroidUtilities.dp(6f))
            }
            for ((k, v) in sec.rows) card.addView(row(fragment, ctx, k, v, rp))
            if (sec === textSection && MessageTools.hasText(msg)) {
                val lv = row(fragment, ctx, LocaleController.getString(R.string.InuDetailsLanguage), "…", rp)
                card.addView(lv)
                languageView = lv.getChildAt(1) as TextView
            }
            column.addView(card, LinearLayout.LayoutParams(-1, -2))
        }
        val scroll = ScrollView(ctx).apply { addView(column) }
        AlertDialog.Builder(ctx, rp)
            .setTitle(LocaleController.getString(R.string.InuMessageDetailsFull))
            .setView(scroll)
            .setPositiveButton(LocaleController.getString(R.string.Close), null)
            .setNeutralButton(LocaleController.getString(R.string.InuDetailsCopyAll)) { _, _ ->
                val all = sections.joinToString("\n\n") { sec -> "[" + sec.title + "]\n" + sec.rows.joinToString("\n") { "${it.first}: ${it.second.replace('\n', ' ')}" } }
                AndroidUtilities.addToClipboard(all)
                BulletinFactory.of(fragment).createCopyBulletin(LocaleController.getString(R.string.InuWarpCopied)).show()
            }
            .show()
        languageView?.let { lv -> detectLanguage(msg.messageOwner.message.orEmpty(), lv) }
    }

    private fun detectLanguage(text: String, target: TextView) {
        val unknown = LocaleController.getString(R.string.InuLanguageUnknown)
        if (!LanguageDetector.hasSupport()) { target.text = unknown; return }
        LanguageDetector.detectLanguage(text, { code ->
            AndroidUtilities.runOnUIThread {
                val locale = LocaleController.getInstance().currentLocale ?: Locale.getDefault()
                target.text = if (code.isNullOrEmpty() || code == "und") unknown
                else Locale.forLanguageTag(code).getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) } + " ($code)"
            }
        }, { AndroidUtilities.runOnUIThread { target.text = unknown } })
    }

    private fun header(ctx: Context, title: String, rp: Theme.ResourcesProvider?) = TextView(ctx).apply {
        text = title
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
        typeface = AndroidUtilities.bold()
        setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader, rp))
        setPadding(AndroidUtilities.dp(4f), AndroidUtilities.dp(14f), AndroidUtilities.dp(4f), AndroidUtilities.dp(6f))
    }

    private fun row(fragment: BaseFragment, ctx: Context, key: String, value: String, rp: Theme.ResourcesProvider?): LinearLayout {
        val keyView = TextView(ctx).apply {
            text = key
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, rp))
        }
        val valueView = TextView(ctx).apply {
            text = value
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack, rp))
            typeface = Typeface.DEFAULT
            gravity = Gravity.START
            setTextIsSelectable(false)
        }
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, AndroidUtilities.dp(6f), 0, AndroidUtilities.dp(6f))
            background = Theme.getSelectorDrawable(false)
            addView(keyView)
            addView(valueView)
            setOnClickListener {
                AndroidUtilities.addToClipboard(valueView.text)
                BulletinFactory.of(fragment).createCopyBulletin(LocaleController.getString(R.string.InuWarpCopied)).show()
            }
        }
    }
}
