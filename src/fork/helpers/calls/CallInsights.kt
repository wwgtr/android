package desu.inugram.helpers.calls

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ChatObject
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessageObject
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.messenger.UserObject
import org.telegram.messenger.voip.VoIPService
import org.telegram.tgnet.TLRPC
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.Theme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// entiny: what the server and the call engine know about the running call (private, group or channel live stream) that the call screen never shows: ids, protocol, telegram relay servers, encryption fingerprint, call settings and every participant's record. the other side's own ip address, which a peer-to-peer call can expose, is always masked
object CallInsights {
    private val stamp = SimpleDateFormat("yyyy-MM-dd  HH:mm:ss", Locale.US)
    private fun date(sec: Int) = if (sec <= 0) "—" else stamp.format(Date(sec * 1000L))
    private fun yes(b: Boolean) = LocaleController.getString(if (b) R.string.InuDetailsYes else R.string.InuCallInfoNo)

    private val IPV4 = Regex("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b")
    private val IPV6 = Regex("\\b(?:[0-9a-fA-F]{1,4}:){2,7}[0-9a-fA-F]{1,4}\\b")

    fun mask(text: String): String = IPV6.replace(IPV4.replace(text, "•.•.•.•"), "•:•")

    private fun peerName(account: Int, peer: TLRPC.Peer?): String {
        val id = MessageObject.getPeerId(peer)
        val mc = MessagesController.getInstance(account)
        return if (id > 0) mc.getUser(id)?.let { UserObject.getUserName(it) } ?: id.toString()
        else mc.getChat(-id)?.title ?: id.toString()
    }

    @JvmStatic
    fun showLive(context: Context?) {
        context ?: return
        val service = VoIPService.getSharedInstance()
        if (service == null) {
            Toast.makeText(context, LocaleController.getString(R.string.InuCallInfoNone), Toast.LENGTH_SHORT).show()
            return
        }
        val text = try {
            if (service.groupCall != null) group(service) else oneToOne(service)
        } catch (e: Throwable) {
            org.telegram.messenger.FileLog.e(e)
            e.toString()
        }
        present(context, text)
    }

    private fun oneToOne(service: VoIPService): String {
        val sb = StringBuilder()
        val call = service.privateCall
        service.user?.let { sb.append(UserObject.getUserName(it)).append("  ").append(it.id).append("\n") }
        sb.append(LocaleController.getString(R.string.InuCallInfoState)).append(": ").append(service.callState).append("\n")
        sb.append(LocaleController.getString(R.string.InuCallInfoDuration)).append(": ").append(service.callDuration / 1000).append("s\n")
        if (call != null) {
            sb.append("\n").append(LocaleController.getString(R.string.InuCallInfoServer)).append("\n")
            sb.append("  id ").append(call.id).append("\n")
            sb.append("  ").append(LocaleController.getString(R.string.InuCallInfoCreated)).append(": ").append(date(call.date)).append("\n")
            if (call.start_date > 0) sb.append("  ").append(LocaleController.getString(R.string.InuCallInfoStarted)).append(": ").append(date(call.start_date)).append("\n")
            if (call.receive_date > 0) sb.append("  ").append(LocaleController.getString(R.string.InuCallInfoRinging)).append(": ").append(date(call.receive_date)).append("\n")
            sb.append("  ").append(LocaleController.getString(R.string.InuCallInfoCaller)).append(": ").append(call.admin_id).append("\n")
            sb.append("  ").append(LocaleController.getString(R.string.InuCallInfoVideo)).append(": ").append(yes(call.video)).append("\n")
            sb.append("  P2P: ").append(yes(call.p2p_allowed)).append("\n")
            if (call.key_fingerprint != 0L) sb.append("  ").append(LocaleController.getString(R.string.InuCallInfoKey)).append(": ").append(String.format(Locale.US, "%016x", call.key_fingerprint)).append("\n")
            call.protocol?.let { p ->
                sb.append("  ").append(LocaleController.getString(R.string.InuCallInfoProtocol)).append(": layer ").append(p.min_layer).append("–").append(p.max_layer)
                sb.append(", udp p2p ").append(yes(p.udp_p2p)).append(", reflector ").append(yes(p.udp_reflector)).append("\n")
                if (p.library_versions.isNotEmpty()) sb.append("  ").append(LocaleController.getString(R.string.InuCallInfoLibraries)).append(": ").append(p.library_versions.joinToString(", ")).append("\n")
            }
            if (call.connections.isNotEmpty()) {
                sb.append("\n").append(LocaleController.getString(R.string.InuCallInfoRelays)).append("\n")
                for (c in call.connections) {
                    val kind = when {
                        c.turn && c.stun -> "turn+stun"
                        c.turn -> "turn"
                        c.stun -> "stun"
                        c.tcp -> "tcp"
                        else -> "reflector"
                    }
                    sb.append("  #").append(c.id).append("  ").append(kind).append("  ").append(c.ip ?: "").append(":").append(c.port)
                    if (!c.ipv6.isNullOrEmpty()) sb.append("  [").append(c.ipv6).append("]")
                    sb.append("\n")
                }
            }
        }
        service.lastError?.takeIf { it.isNotEmpty() }?.let { sb.append("\n").append(LocaleController.getString(R.string.InuCallInfoError)).append(": ").append(it).append("\n") }
        // entiny: relay servers above belong to telegram; the engine's own report can also carry the other person's address, so only that part is masked
        service.debugString?.takeIf { it.isNotEmpty() }?.let { sb.append("\n").append(LocaleController.getString(R.string.InuCallInfoEngine)).append("\n").append(mask(it)).append("\n") }
        return sb.toString()
    }

    private fun group(service: VoIPService): String {
        val sb = StringBuilder()
        val account = service.account
        val c = service.groupCall
        val g = c.call
        service.chat?.let { sb.append(it.title).append("  ").append(-it.id).append("\n") }
        if (g != null) {
            sb.append(LocaleController.getString(R.string.InuCallInfoServer)).append("\n")
            sb.append("  id ").append(g.id).append("  v").append(g.version).append("\n")
            g.title?.takeIf { it.isNotEmpty() }?.let { sb.append("  ").append(it).append("\n") }
            sb.append("  ").append(LocaleController.getString(R.string.InuCallInfoParticipants)).append(": ").append(g.participants_count).append("\n")
            if (g.stream_dc_id != 0) sb.append("  ").append(LocaleController.getString(R.string.InuCallInfoStreamDc)).append(": DC").append(g.stream_dc_id).append("\n")
            sb.append("  ").append(LocaleController.getString(R.string.InuCallInfoLiveStream)).append(": ").append(yes(g.rtmp_stream)).append("\n")
            sb.append("  ").append(LocaleController.getString(R.string.InuCallInfoListenersHidden)).append(": ").append(yes(g.listeners_hidden)).append("\n")
            sb.append("  ").append(LocaleController.getString(R.string.InuCallInfoJoinMuted)).append(": ").append(yes(g.join_muted)).append("\n")
            sb.append("  ").append(LocaleController.getString(R.string.InuCallInfoVideo)).append(": ").append(yes(g.can_start_video)).append("  ").append(g.unmuted_video_count).append("/").append(g.unmuted_video_limit).append("\n")
            if (g.record_start_date > 0) sb.append("  ").append(LocaleController.getString(R.string.InuCallInfoRecording)).append(": ").append(date(g.record_start_date)).append(if (g.record_video_active) " (video)" else "").append("\n")
            if (g.schedule_date > 0) sb.append("  ").append(LocaleController.getString(R.string.InuCallInfoScheduled)).append(": ").append(date(g.schedule_date)).append("\n")
            if (g.send_paid_messages_stars > 0) sb.append("  ").append(LocaleController.getString(R.string.InuCallInfoPaidStars)).append(": ").append(g.send_paid_messages_stars).append("\n")
            g.invite_link?.takeIf { it.isNotEmpty() }?.let { sb.append("  ").append(it).append("\n") }
        }
        val list = c.sortedParticipants.toList()
        if (list.isNotEmpty()) {
            sb.append("\n").append(LocaleController.getString(R.string.InuCallInfoParticipants)).append(" (").append(list.size).append(")\n")
            for (p in list) {
                sb.append("• ").append(peerName(account, p.peer)).append("  ").append(MessageObject.getPeerId(p.peer)).append(if (p.self) "  ★" else "").append("\n")
                sb.append("   ").append(LocaleController.getString(R.string.InuCallInfoJoined)).append(" ").append(date(p.date))
                if (p.active_date > 0) sb.append("  ·  ").append(LocaleController.getString(R.string.InuCallInfoActive)).append(" ").append(date(p.active_date))
                sb.append("\n   ssrc ").append(p.source.toLong() and 0xffffffffL)
                if (p.volume > 0) sb.append("  ·  ").append(LocaleController.getString(R.string.InuCallInfoVolume)).append(" ").append(p.volume / 100).append("%").append(if (p.volume_by_admin) " (admin)" else "")
                sb.append("\n   ")
                val flags = ArrayList<String>()
                if (p.muted) flags.add(LocaleController.getString(if (p.can_self_unmute) R.string.InuCallInfoMutedSelf else R.string.InuCallInfoMutedAdmin))
                if (p.muted_by_you) flags.add(LocaleController.getString(R.string.InuCallInfoMutedByYou))
                if (p.raise_hand_rating != 0L) flags.add(LocaleController.getString(R.string.InuCallInfoHand) + " " + p.raise_hand_rating)
                if (p.video != null) flags.add(LocaleController.getString(R.string.InuCallInfoCamera))
                if (p.presentation != null) flags.add(LocaleController.getString(R.string.InuCallInfoScreen))
                if (p.paid_stars_total > 0) flags.add("⭐ " + p.paid_stars_total)
                sb.append(flags.joinToString("  ·  ").ifEmpty { "—" }).append("\n")
                p.about?.takeIf { it.isNotEmpty() }?.let { sb.append("   ").append(it).append("\n") }
            }
        }
        service.debugString?.takeIf { it.isNotEmpty() }?.let { sb.append("\n").append(LocaleController.getString(R.string.InuCallInfoEngine)).append("\n").append(mask(it)).append("\n") }
        return sb.toString()
    }

    fun present(context: Context, text: String) {
        val view = TextView(context).apply {
            setText(text)
            setTextIsSelectable(true)
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
            typeface = Typeface.MONOSPACE
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            setPadding(AndroidUtilities.dp(20f), AndroidUtilities.dp(6f), AndroidUtilities.dp(20f), AndroidUtilities.dp(6f))
        }
        val scroll = ScrollView(context).apply { addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)) }
        AlertDialog.Builder(context)
            .setTitle(LocaleController.getString(R.string.InuCallInfoTitle))
            .setView(scroll)
            .setPositiveButton(LocaleController.getString(R.string.OK), null)
            .setNeutralButton(LocaleController.getString(R.string.InuDetailsCopyAll)) { _, _ -> AndroidUtilities.addToClipboard(text) }
            .show()
    }

    // entiny: the call record kept in a chat's service message
    fun messageRows(action: TLRPC.MessageAction?): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        when (action) {
            is TLRPC.TL_messageActionPhoneCall -> {
                out.add("Call id" to action.call_id.toString())
                out.add(LocaleController.getString(R.string.InuCallInfoDuration) to "${action.duration}s")
                out.add(LocaleController.getString(R.string.InuCallInfoVideo) to yes(action.video))
                action.reason?.let { out.add(LocaleController.getString(R.string.InuCallInfoReason) to it.javaClass.simpleName.removePrefix("TL_phoneCallDiscardReason")) }
            }
            is TLRPC.TL_messageActionGroupCall -> {
                action.call?.let { out.add("Call id" to it.id.toString()) }
                if (action.duration > 0) out.add(LocaleController.getString(R.string.InuCallInfoDuration) to "${action.duration}s")
            }
            is TLRPC.TL_messageActionGroupCallScheduled -> {
                action.call?.let { out.add("Call id" to it.id.toString()) }
                out.add(LocaleController.getString(R.string.InuCallInfoScheduled) to date(action.schedule_date))
            }
            else -> {}
        }
        return out
    }
}
