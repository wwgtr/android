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
import org.telegram.tgnet.tl.TL_stars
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
        if (desu.inugram.InuConfig.LOCATION_DETAILS.value) location(msg)?.let { out.add(it) }
        if (desu.inugram.InuConfig.GIFT_DETAILS.value) giftDetails(fragment, msg)?.let { out.add(it) }
        if (desu.inugram.InuConfig.STAR_REACTION_DETAILS.value) starReactions(fragment, msg)?.let { out.add(it) }
        if (desu.inugram.InuConfig.VIEW_ONCE_DETAILS.value) viewOnce(msg)?.let { out.add(it) }
        if (desu.inugram.InuConfig.MESSAGE_DETAILS_HIDDEN.value) hidden(fragment, msg, out)
        return out
    }

    // entiny: data telegram sends with a message but never draws: link targets behind text, bot button payloads, other video qualities, the sticker pack, the sender's data center and rough sign-up date, restriction and fact-check notes
    private fun hidden(fragment: BaseFragment, msg: MessageObject, out: ArrayList<Section>) {
        val owner = msg.messageOwner ?: return
        val text = owner.message.orEmpty()

        val links = Section(LocaleController.getString(R.string.InuDetailsHiddenLinks))
        var customEmoji = 0
        owner.entities?.forEach { e ->
            val label = runCatching { text.substring(e.offset, (e.offset + e.length).coerceAtMost(text.length)) }.getOrDefault("")
            when (e) {
                is TLRPC.TL_messageEntityTextUrl -> links.rows.add(label to (e.url ?: ""))
                is TLRPC.TL_messageEntityMentionName -> links.rows.add(label to (peerLabel(fragment, e.user_id) ?: e.user_id.toString()))
                // entiny: each custom emoji's id is listed, so a premium emoji can be named exactly (e.g. for the owner's badge)
                is TLRPC.TL_messageEntityCustomEmoji -> {
                    customEmoji++
                    links.rows.add(label to e.document_id.toString())
                }
                else -> {}
            }
        }
        if (customEmoji > 0) links.add(R.string.InuDetailsCustomEmoji, customEmoji)
        if (links.rows.isNotEmpty()) out.add(links)

        val markup = owner.reply_markup
        if (markup is TLRPC.TL_replyInlineMarkup && markup.rows.isNotEmpty()) {
            val buttons = Section(LocaleController.getString(R.string.InuDetailsButtons))
            for (row in markup.rows) for (b in row.buttons) {
                val type = b.type
                val value = when (type) {
                    is org.telegram.tgnet.tl.TL_keyboard.TL_inlineButtonTypeCallback -> LocaleController.getString(R.string.InuDetailsCallback) + ": " + payload(type.data)
                    is org.telegram.tgnet.tl.TL_keyboard.TL_inlineButtonTypeSwitchInline -> "@ " + (type.query ?: "")
                    is org.telegram.tgnet.tl.TL_keyboard.TL_inlineButtonTypeCopy -> LocaleController.getString(R.string.InuDetailsCopyText) + ": " + (type.copy_text ?: "")
                    else -> b.url ?: type?.javaClass?.simpleName?.removePrefix("TL_inlineButtonType").orEmpty()
                }
                buttons.rows.add((b.text ?: "") to value)
            }
            if (buttons.rows.isNotEmpty()) out.add(buttons)
        }

        val extra = Section(LocaleController.getString(R.string.InuDetailsHidden))
        owner.media?.alt_documents?.takeIf { it.isNotEmpty() }?.let { alts ->
            extra.add(R.string.InuDetailsQualities, alts.joinToString("\n") { d ->
                val v = d.attributes?.firstOrNull { it is TLRPC.TL_documentAttributeVideo } as? TLRPC.TL_documentAttributeVideo
                val res = v?.let { "${it.w}×${it.h}" } ?: "?"
                val codec = v?.video_codec?.let { " $it" }.orEmpty()
                "$res$codec  " + AndroidUtilities.formatFileSize(d.size)
            })
        }
        val doc = owner.media?.document
        doc?.attributes?.forEach { a ->
            if (a is TLRPC.TL_documentAttributeSticker || a is TLRPC.TL_documentAttributeCustomEmoji) {
                val data = org.telegram.messenger.MediaDataController.getInstance(fragment.currentAccount)
                val set = when (val st = a.stickerset) {
                    is TLRPC.TL_inputStickerSetID -> data.getStickerSetById(st.id)
                    is TLRPC.TL_inputStickerSetShortName -> data.getStickerSetByName(st.short_name)
                    else -> null
                }
                set?.set?.let { extra.add(R.string.InuDetailsStickerPack, it.title + "\nt.me/addstickers/" + it.short_name) }
            }
        }
        val sender = msg.fromChatId
        if (sender > 0) {
            fragment.messagesController.getUser(sender)?.photo?.dc_id?.takeIf { it > 0 }?.let { extra.add(R.string.InuDetailsSenderDc, "DC$it") }
            signUp(sender)?.let { extra.add(R.string.InuDetailsSignUp, it) }
        }
        owner.restriction_reason?.forEach { r -> extra.rows.add(LocaleController.getString(R.string.InuDetailsRestriction) to "${r.platform}: ${r.reason}\n${r.text}") }
        owner.factcheck?.let { f ->
            val body = f.text?.text.orEmpty()
            extra.add(R.string.InuDetailsFactCheck, listOfNotNull(f.country, body.ifEmpty { null }).joinToString("\n"))
        }
        if (owner.via_business_bot_id != 0L) extra.add(R.string.InuDetailsBusinessBot, peerLabel(fragment, owner.via_business_bot_id))
        owner.saved_peer_id?.let { extra.add(R.string.InuDetailsSavedPeer, peerLabel(fragment, MessageObject.getPeerId(it))) }
        owner.fwd_from?.psa_type?.let { extra.add(R.string.InuDetailsPsa, it) }
        if (owner.from_boosts_applied > 0) extra.add(R.string.InuDetailsBoosts, owner.from_boosts_applied)
        if (owner.quick_reply_shortcut_id != 0) extra.add(R.string.InuDetailsQuickReply, owner.quick_reply_shortcut_id)
        extra.flag(R.string.InuDetailsInvertMedia, owner.invert_media)
        extra.flag(R.string.InuDetailsProcessing, owner.video_processing_pending)
        if (extra.rows.isNotEmpty()) out.add(extra)
        desu.inugram.helpers.calls.CallInsights.messageRows(owner.action).takeIf { it.isNotEmpty() }?.let { rows ->
            out.add(Section(LocaleController.getString(R.string.InuCallInfoTitle)).also { it.rows.addAll(rows) })
        }
        fileMeta(fragment, msg)?.let { out.add(it) }
    }

    private fun fileMeta(fragment: BaseFragment, msg: MessageObject): Section? {
        val owner = msg.messageOwner ?: return null
        val media = owner.media ?: return null
        val doc = media.document
        if (doc == null && media.photo == null) return null
        val s = Section(LocaleController.getString(R.string.InuDetailsFileMeta))
        val file = runCatching { FileLoader.getInstance(fragment.currentAccount).getPathToMessage(owner) }.getOrNull()?.takeIf { it.exists() }
            ?: owner.attachPath?.takeIf { it.isNotEmpty() }?.let { java.io.File(it) }?.takeIf { it.exists() }
        val name = doc?.let { FileLoader.getDocumentFileName(it) }
        if (file == null) {
            MediaInsights.fromName(name)?.let { g -> s.add(R.string.InuDetailsDeviceGuess, osLabel(g)) }
            s.add(R.string.InuDetailsFileMetaNote, LocaleController.getString(R.string.InuDetailsDownloadForMeta))
            return s
        }
        val rows = MediaInsights.rows(file, doc?.mime_type)
        s.rows.addAll(rows)
        val guess = MediaInsights.guess(file, name, rows)
        if (guess != null) s.add(R.string.InuDetailsDeviceGuess, osLabel(guess))
        if (rows.isEmpty() && doc == null) s.add(R.string.InuDetailsFileMetaNote, LocaleController.getString(R.string.InuDetailsCompressedNoMeta))
        return if (s.rows.isEmpty()) null else s
    }

    private fun osLabel(g: MediaInsights.Guess): String =
        LocaleController.getString(if (g.os == MediaInsights.Os.IOS) R.string.InuDetailsOsIos else R.string.InuDetailsOsAndroid) + "\n" + g.reason

    private fun payload(data: ByteArray?): String {
        if (data == null || data.isEmpty()) return "—"
        val text = String(data, Charsets.UTF_8)
        val printable = text.all { it == '\n' || it == '\t' || !Character.isISOControl(it) } && !text.contains('\uFFFD')
        return if (printable) text else data.joinToString("") { String.format(Locale.US, "%02x", it) } + "  (hex)"
    }

    // entiny: user ids grow with time, so known sign-up dates at a few ids give a rough date by interpolation (anchors from the getids bot)
    private val ANCHORS = longArrayOf(
        2768409, 1383264000, 7679610, 1388448000, 11538514, 1391212000, 15835244, 1392940000, 23646077, 1393459000,
        38015510, 1393632000, 44634663, 1399334000, 46145305, 1400198000, 54845238, 1411257000, 63263518, 1414454000,
        101260938, 1425600000, 111220210, 1429574000, 116812045, 1437696000, 122600695, 1437782000, 124872445, 1439856000,
        130029930, 1441324000, 133909606, 1444176000, 157242073, 1446768000, 171295414, 1457481000, 181783990, 1460246000,
        222021233, 1465344000, 225034354, 1466208000, 278941742, 1473465000, 285253072, 1476835000, 294851037, 1479600000,
        297621225, 1481846000, 328594461, 1482969000, 337808429, 1487707000, 341546272, 1487782000, 352940995, 1487894000,
        369669043, 1490918000, 400169472, 1501459000, 805158066, 1563208000, 1974255900, 1634000000, 5795034000, 1662076800,
        6227468000, 1679270400, 7583599300, 1739664000, 7947063900, 1754092800, 8235679900, 1758758400,
    )

    @JvmStatic
    fun signUp(id: Long): String? {
        val n = ANCHORS.size / 2
        val month = SimpleDateFormat("yyyy-MM", Locale.US)
        if (id < ANCHORS[0]) return "< " + month.format(Date(ANCHORS[1] * 1000L))
        if (id > ANCHORS[(n - 1) * 2]) return "> " + month.format(Date(ANCHORS[(n - 1) * 2 + 1] * 1000L))
        for (i in 0 until n - 1) {
            val a = ANCHORS[i * 2]
            val b = ANCHORS[i * 2 + 2]
            if (id in a..b) {
                val ta = ANCHORS[i * 2 + 1]
                val tb = ANCHORS[i * 2 + 3]
                val t = ta + (tb - ta) * (id - a).toDouble() / (b - a).coerceAtLeast(1)
                return "≈ " + month.format(Date(t.toLong() * 1000L))
            }
        }
        return null
    }

    // entiny: everything the client knows about a self-destructing or view-once message
    private fun viewOnce(msg: MessageObject): Section? {
        val owner = msg.messageOwner ?: return null
        val ttl = owner.media?.ttl_seconds ?: 0
        val once = ttl == 0x7FFFFFFF
        val timed = ttl in 1 until 0x7FFFFFFF
        if (!once && !timed && !msg.isVoiceOnce && !msg.isRoundOnce && owner.destroyTime == 0 && owner.ttl == 0) return null
        val s = Section(LocaleController.getString(R.string.InuDetailsSelfDestruct))
        when {
            once || msg.isVoiceOnce || msg.isRoundOnce -> s.add(R.string.InuDetailsVoKind, LocaleController.getString(R.string.InuDetailsVoOnce))
            timed -> s.add(R.string.InuDetailsVoKind, LocaleController.getString(R.string.InuDetailsVoTimed) + " " + fmtDuration(ttl))
        }
        if (owner.ttl > 0) s.add(R.string.InuDetailsAutoDelete, fmtDuration(owner.ttl))
        if (owner.destroyTime > 0) s.add(R.string.InuDetailsVoDestroyAt, date(owner.destroyTime.toInt()))
        s.flag(R.string.InuDetailsVoOut, msg.isOut)
        s.flag(R.string.InuDetailsVoRead, !msg.isContentUnread)
        s.flag(R.string.InuDetailsVoKept, desu.inugram.helpers.archive.DeletedMessagesHelper.isKept(msg))
        msg.document?.let { d ->
            s.add(R.string.InuDetailsVoSize, AndroidUtilities.formatFileSize(d.size))
            d.dc_id.takeIf { it > 0 }?.let { s.add(R.string.InuDetailsSenderDc, "DC$it") }
        }
        owner.media?.photo?.let { p -> p.dc_id.takeIf { it > 0 }?.let { s.add(R.string.InuDetailsSenderDc, "DC$it") } }
        return if (s.rows.isEmpty()) null else s
    }

    // entiny: the fields telegram attaches to a location/venue/live message but never draws: exact accuracy, access hash, venue provider ids, compass heading, live period, proximity radius and whether the broadcast is still running
    private fun location(msg: MessageObject): Section? {
        val m = msg.messageOwner?.media ?: return null
        val isGeo = m is TLRPC.TL_messageMediaGeo
        val isVenue = m is TLRPC.TL_messageMediaVenue
        val isLive = m is TLRPC.TL_messageMediaGeoLive
        if (!isGeo && !isVenue && !isLive) return null
        val s = Section(LocaleController.getString(R.string.InuDetailsLocationSection))
        (m.geo as? TLRPC.TL_geoPoint)?.let { g ->
            s.add(R.string.InuDetailsLocation, String.format(Locale.US, "%.6f, %.6f", g.lat, g._long))
            if (g.accuracy_radius > 0) s.add(R.string.InuDetailsAccuracy, "±${g.accuracy_radius} m")
            if (g.access_hash != 0L) s.add(R.string.InuDetailsAccessHash, g.access_hash)
            s.add(R.string.InuDetailsMapLink, String.format(Locale.US, "https://maps.google.com/?q=%.6f,%.6f", g.lat, g._long))
        }
        if (isVenue) {
            s.add(R.string.InuDetailsTitle, m.title)
            s.add(R.string.InuDetailsAddress, m.address)
            s.add(R.string.InuDetailsProvider, m.provider)
            s.add(R.string.InuDetailsVenueId, m.venue_id)
            s.add(R.string.InuDetailsVenueType, m.venue_type)
        }
        if (isLive) {
            if (m.heading > 0) s.add(R.string.InuDetailsHeading, "${m.heading}°  ${cardinal(m.heading)}")
            if (m.period > 0) s.add(R.string.InuDetailsLivePeriod, fmtDuration(m.period))
            if (m.proximity_notification_radius > 0) s.add(R.string.InuDetailsProximity, "${m.proximity_notification_radius} m")
            val owner = msg.messageOwner
            val start = owner.date
            val last = if (owner.edit_date > 0) owner.edit_date else start
            s.add(R.string.InuDetailsLiveUpdated, date(last))
            val now = (System.currentTimeMillis() / 1000L).toInt()
            val expiry = start + m.period
            s.add(
                R.string.InuDetailsLiveStatus,
                if (now < expiry) LocaleController.getString(R.string.InuDetailsLiveActive) + "  (" + fmtDuration(expiry - now) + ")"
                else LocaleController.getString(R.string.InuDetailsLiveExpired)
            )
        }
        return if (s.rows.isEmpty()) null else s
    }

    // entiny: everything telegram carries on a star gift but only partly shows: price and conversion/upgrade/resale values, blockchain address and export date, availability and edition number, the full attribute rarity, the gift's provenance, and the sender even when the name was hidden
    private fun giftDetails(fragment: BaseFragment, msg: MessageObject): Section? {
        val action = msg.messageOwner?.action
        val gift: TL_stars.StarGift?
        val nameHidden: Boolean
        val fromPeer: TLRPC.Peer?
        val toPeer: TLRPC.Peer?
        val num: Int
        val exportAt: Int
        when (action) {
            is TLRPC.TL_messageActionStarGift -> {
                gift = action.gift; nameHidden = action.name_hidden; fromPeer = action.from_id; toPeer = action.to_id; num = action.gift_num; exportAt = 0
            }
            is TLRPC.TL_messageActionStarGiftUnique -> {
                gift = action.gift; nameHidden = action.name_hidden; fromPeer = action.from_id; toPeer = action.peer; num = 0; exportAt = action.can_export_at
            }
            else -> return null
        }
        if (gift == null) return null
        val s = Section(LocaleController.getString(R.string.InuGiftTitle))
        val unique = gift is TL_stars.TL_starGiftUnique
        s.add(R.string.InuDetailsMediaType, LocaleController.getString(if (unique) R.string.InuGiftUnique else R.string.InuGiftRegular))
        gift.title?.let { s.add(R.string.InuDetailsTitle, it) }
        gift.slug?.takeIf { it.isNotEmpty() }?.let { s.add(R.string.InuGiftLink, "t.me/nft/$it") }
        val number = if (gift.num > 0) gift.num else num
        if (number > 0) s.add(R.string.InuGiftNumber, "#$number")
        if (gift.stars > 0) s.add(R.string.InuGiftPrice, "${gift.stars} ⭐")
        if (gift.availability_total > 0) s.add(R.string.InuGiftAvailability, "${gift.availability_remains} / ${gift.availability_total}")
        if (gift.availability_issued > 0) s.add(R.string.InuGiftIssued, gift.availability_issued)
        if (gift.convert_stars > 0) s.add(R.string.InuGiftConvert, "${gift.convert_stars} ⭐")
        if (gift.upgrade_stars > 0) s.add(R.string.InuGiftUpgrade, "${gift.upgrade_stars} ⭐")
        if (gift.resell_min_stars > 0) s.add(R.string.InuGiftResell, "${gift.resell_min_stars} ⭐")
        if (gift.value_amount > 0) s.add(R.string.InuGiftValue, (gift.value_amount.toString() + " " + (gift.value_currency ?: "")).trim())
        if (gift.value_usd_amount > 0) s.add(R.string.InuGiftValueUsd, gift.value_usd_amount)
        if (gift.fee_bps > 0) s.add(R.string.InuGiftFee, String.format(Locale.US, "%.2f%%", gift.fee_bps / 100.0))
        gift.gift_address?.takeIf { it.isNotEmpty() }?.let { s.add(R.string.InuGiftAddress, it) }
        gift.owner_address?.takeIf { it.isNotEmpty() }?.let { s.add(R.string.InuGiftOwnerAddress, it) }
        if (exportAt > 0) s.add(R.string.InuGiftExportAt, date(exportAt))
        gift.released_by?.let { s.add(R.string.InuGiftReleasedBy, peerLabel(fragment, MessageObject.getPeerId(it))) }
        if (fromPeer != null) {
            val label = peerLabel(fragment, MessageObject.getPeerId(fromPeer))
            s.add(if (nameHidden) R.string.InuGiftHiddenSender else R.string.InuDetailsSender, label)
        } else if (nameHidden) {
            s.add(R.string.InuDetailsSender, LocaleController.getString(R.string.InuGiftAnonymous))
        }
        toPeer?.let { s.add(R.string.InuGiftRecipient, peerLabel(fragment, MessageObject.getPeerId(it))) }
        s.flag(R.string.InuGiftConverted, action is TLRPC.TL_messageActionStarGift && action.converted)
        s.flag(R.string.InuGiftUpgraded, action is TLRPC.TL_messageActionStarGift && action.upgraded)
        s.flag(R.string.InuGiftTransferred, (action as? TLRPC.TL_messageActionStarGift)?.transferred == true || (action as? TLRPC.TL_messageActionStarGiftUnique)?.transferred == true)
        s.flag(R.string.InuGiftRefunded, (action as? TLRPC.TL_messageActionStarGift)?.refunded == true || (action as? TLRPC.TL_messageActionStarGiftUnique)?.refunded == true)
        for (attr in gift.attributes.orEmpty()) {
            val permille = runCatching { attr.getRarityPermille() }.getOrDefault(0)
            val rarity = if (permille > 0) "  (" + String.format(Locale.US, "%.1f%%", permille / 10.0) + ")" else ""
            when (attr) {
                is TL_stars.starGiftAttributeModel -> s.add(R.string.InuGiftModel, (attr.name ?: "") + rarity)
                is TL_stars.starGiftAttributePattern -> s.add(R.string.InuGiftPattern, (attr.name ?: "") + rarity)
                is TL_stars.starGiftAttributeBackdrop -> s.add(R.string.InuGiftBackdrop, (attr.name ?: "") + rarity)
                is TL_stars.starGiftAttributeOriginalDetails -> {
                    val from = attr.sender_id?.let { peerLabel(fragment, MessageObject.getPeerId(it)) }
                    val to = attr.recipient_id?.let { peerLabel(fragment, MessageObject.getPeerId(it)) }
                    val parts = listOfNotNull(from?.let { "→ $it" }, to?.let { "⇒ $it" }, date(attr.date), attr.message?.text?.takeIf { it.isNotEmpty() })
                    if (parts.isNotEmpty()) s.add(R.string.InuGiftOrigin, parts.joinToString("\n"))
                }
                else -> {}
            }
        }
        return if (s.rows.isEmpty()) null else s
    }

    // entiny: the paid-reaction senders and their exact star counts, including who stayed anonymous; the client gets the top list but the stock sheet only draws a few avatars
    private fun starReactions(fragment: BaseFragment, msg: MessageObject): Section? {
        val reactions = msg.messageOwner?.reactions ?: return null
        val paid = reactions.results?.firstOrNull { it.reaction is TLRPC.TL_reactionPaid }
        val reactors = reactions.top_reactors.orEmpty()
        if (paid == null && reactors.isEmpty()) return null
        val s = Section(LocaleController.getString(R.string.InuStarReactTitle))
        if (paid != null && paid.count > 0) s.add(R.string.InuStarReactTotal, "${paid.count} ⭐")
        if (reactors.isNotEmpty()) s.add(R.string.InuStarReactCount, reactors.size)
        for (r in reactors.sortedByDescending { it.count }) {
            val who = when {
                r.peer_id != null -> peerLabel(fragment, MessageObject.getPeerId(r.peer_id))
                r.anonymous -> LocaleController.getString(R.string.InuGiftAnonymous)
                else -> "?"
            }
            val tag = listOfNotNull(
                if (r.top) "★" else null,
                if (r.my) "•" else null,
                if (r.anonymous && r.peer_id != null) LocaleController.getString(R.string.InuGiftHiddenSender) else null
            ).joinToString(" ")
            s.rows.add(((who ?: "?") + (if (tag.isNotEmpty()) "  $tag" else "")) to "${r.count} ⭐")
        }
        return if (s.rows.isEmpty()) null else s
    }

    private fun cardinal(deg: Int): String {
        val dirs = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        return dirs[((((deg % 360) + 360) % 360) + 22) / 45 % 8]
    }

    private fun fmtDuration(sec: Int): String = when {
        sec >= 86400 -> (sec / 86400).toString() + "d"
        sec >= 3600 -> (sec / 3600).toString() + "h"
        sec >= 60 -> (sec / 60).toString() + "m"
        else -> sec.toString() + "s"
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
