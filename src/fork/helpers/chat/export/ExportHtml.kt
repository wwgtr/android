package desu.inugram.helpers.chat.export

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MessagesController
import org.telegram.messenger.R
import org.telegram.tgnet.TLRPC
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal object ExportHtml {
    private const val PREVIEW_MAX_SIDE = 640

    private val PALETTE = arrayOf("#e17076", "#7bc862", "#e5ca77", "#65aadd", "#a695e7", "#ee7aae", "#6ec9cb", "#faa774")

    private fun colorFor(id: Long): String = PALETTE[((id % PALETTE.size) + PALETTE.size).toInt() % PALETTE.size]

    private fun initials(name: String): String =
        name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2).joinToString("") { it.substring(0, 1) }.uppercase(Locale.getDefault()).ifEmpty { "?" }

    private fun linkify(escaped: String): String =
        escaped.replace(Regex("(https?://[^\\s<]+)")) { "<a href=\"${it.value}\" target=\"_blank\" rel=\"noopener\">${it.value}</a>" }

    private const val CSS = ":root{color-scheme:light dark;--bg:#e7ebf0;--card:#fff;--out:#e3fee0;--text:#17242d;--muted:#6a7786;--accent:#3a8bdd;--line:rgba(0,0,0,.08)}" +
        "html.dark{--bg:#0e1621;--card:#182533;--out:#2b5278;--text:#e9eef2;--muted:#8a97a3;--accent:#6ab3f3;--line:rgba(255,255,255,.08)}" +
        "*{box-sizing:border-box}body{font-family:system-ui,-apple-system,'Segoe UI',Roboto,'Noto Sans Arabic',Tahoma,sans-serif;margin:0;background:var(--bg);color:var(--text)}" +
        ".wrap{max-width:820px;margin:0 auto;padding:0 10px 60px}" +
        ".head{display:flex;gap:14px;align-items:center;background:var(--card);border-radius:18px;padding:16px;margin:14px 0}" +
        ".ava{width:52px;height:52px;border-radius:50%;display:flex;align-items:center;justify-content:center;color:#fff;font-weight:700;font-size:20px;flex:none}" +
        ".ava.s{width:34px;height:34px;font-size:13px;align-self:flex-end}" +
        ".head h1{font-size:19px;margin:0 0 4px}.meta{color:var(--muted);font-size:13px;line-height:1.6}" +
        ".bar{position:sticky;top:0;z-index:5;display:flex;flex-wrap:wrap;gap:8px;padding:10px 0;background:var(--bg)}" +
        ".bar input,.bar select,.bar button{font:inherit;font-size:14px;border:1px solid var(--line);background:var(--card);color:var(--text);border-radius:12px;padding:8px 10px}" +
        ".bar input[type=search]{flex:1;min-width:140px}.bar button{cursor:pointer}" +
        ".day{position:sticky;top:58px;z-index:4;text-align:center;margin:14px 0 8px}.day span{background:rgba(0,0,0,.35);color:#fff;font-size:13px;padding:4px 12px;border-radius:14px}" +
        ".row{display:flex;gap:8px;margin:3px 0;align-items:flex-end}.row.out{flex-direction:row-reverse}" +
        ".bub{max-width:min(80%,560px);background:var(--card);border-radius:16px;padding:7px 11px 5px;box-shadow:0 1px 1px var(--line)}" +
        ".row.out .bub{background:var(--out)}" +
        ".name{font-weight:600;font-size:13.5px;margin-bottom:2px}.fwd{font-size:12.5px;color:var(--accent);margin-bottom:3px}" +
        ".quote{display:block;border-inline-start:3px solid var(--accent);background:rgba(58,139,221,.10);border-radius:6px;padding:4px 8px;margin:2px 0 5px;font-size:13px;color:inherit;text-decoration:none}" +
        ".quote b{display:block;color:var(--accent);font-size:12.5px}.quote span{color:var(--muted);display:block;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}" +
        ".text{font-size:15px;line-height:1.45;white-space:pre-wrap;word-wrap:break-word}.text a{color:var(--accent)}" +
        ".foot{display:flex;flex-wrap:wrap;gap:6px;justify-content:flex-end;align-items:center;font-size:11.5px;color:var(--muted);margin-top:3px}" +
        ".rx{background:rgba(58,139,221,.14);border-radius:10px;padding:1px 7px;font-size:12.5px;color:var(--text)}" +
        ".service{text-align:center;margin:8px 0}.service span{background:rgba(0,0,0,.25);color:#fff;font-size:12.5px;padding:3px 10px;border-radius:12px}" +
        ".media img,.media video{max-width:100%;max-height:440px;border-radius:12px;display:block;margin:4px 0;cursor:zoom-in}" +
        ".media img.sticker{max-width:170px;background:none;cursor:default}audio{width:100%;min-width:220px}" +
        ".file{display:flex;gap:10px;align-items:center;text-decoration:none;color:inherit;padding:4px 0}.file i{width:40px;height:40px;border-radius:50%;background:var(--accent);display:flex;align-items:center;justify-content:center;color:#fff;font-style:normal}" +
        ".missing{font-size:13px;color:#c0504d}mark{background:#ffd54f;color:#000;border-radius:3px}.hl .bub{outline:2px solid var(--accent)}" +
        "#lb{position:fixed;inset:0;background:rgba(0,0,0,.92);display:none;align-items:center;justify-content:center;z-index:9}#lb img{max-width:96%;max-height:96%}" +
        ".hidden{display:none!important}@media print{.bar{display:none}.day{position:static}body{background:#fff}}"

    private const val JS = "(function(){var d=document,h=d.documentElement,q=d.getElementById('q'),s=d.getElementById('who'),j=d.getElementById('jump'),t=d.getElementById('theme');" +
        "try{if(localStorage.getItem('inu-theme')==='dark'||(!localStorage.getItem('inu-theme')&&matchMedia('(prefers-color-scheme: dark)').matches))h.classList.add('dark')}catch(e){}" +
        "t.onclick=function(){h.classList.toggle('dark');try{localStorage.setItem('inu-theme',h.classList.contains('dark')?'dark':'light')}catch(e){}};" +
        "var rows=[].slice.call(d.querySelectorAll('.row'));rows.forEach(function(r){var x=r.querySelector('.text');if(x)x.setAttribute('data-raw',x.innerHTML)});" +
        "function apply(){var term=(q.value||'').trim().toLowerCase(),who=s.value;rows.forEach(function(r){var x=r.querySelector('.text'),ok=(!who||r.getAttribute('data-from')===who);" +
        "if(x){x.innerHTML=x.getAttribute('data-raw');if(term){var txt=x.textContent.toLowerCase();if(txt.indexOf(term)<0)ok=false;else{x.innerHTML=x.innerHTML.replace(new RegExp('('+term.replace(/[.*+?^\${}()|[\\]\\\\]/g,'\\\\$&')+')(?![^<]*>)','gi'),'<mark>$1</mark>')}}}else if(term)ok=false;" +
        "r.classList.toggle('hidden',!ok)})}q.oninput=apply;s.onchange=apply;" +
        "j.onchange=function(){var e=d.getElementById('d'+j.value);if(e)e.scrollIntoView({behavior:'smooth'})};" +
        "d.addEventListener('click',function(e){var a=e.target.closest&&e.target.closest('a.quote');if(a){var m=d.querySelector(a.getAttribute('href'));if(m){e.preventDefault();m.scrollIntoView({behavior:'smooth',block:'center'});m.classList.add('hl');setTimeout(function(){m.classList.remove('hl')},1600)}}" +
        "var i=e.target;if(i.tagName==='IMG'&&!i.classList.contains('sticker')){e.preventDefault();var lb=d.getElementById('lb');lb.firstChild.src=i.src;lb.style.display='flex'}});" +
        "d.getElementById('lb').onclick=function(){this.style.display='none'}})();"

    internal fun build(
        session: ExportSession,
        controller: MessagesController,
        title: String,
        items: List<ExportItem>,
    ): String {
        val byMessage = HashMap<Int, ExportItem>()
        for (item in items) byMessage[item.message.id] = item
        val sorted = session.collected.sortedBy { it.date }
        val byId = HashMap<Int, TLRPC.Message>()
        for (m in sorted) byId[m.id] = m
        val group = session.dialogId < 0
        val rtl = LocaleController.isRTL
        val senders = LinkedHashMap<Long, String>()
        for (m in sorted) {
            val peer = m.from_id ?: continue
            val id = org.telegram.messenger.MessageObject.getPeerId(peer)
            if (id != 0L && !senders.containsKey(id)) senders[id] = ExportPeers.displayName(controller, peer)
        }
        val dayFmt = SimpleDateFormat("EEEE d MMMM yyyy", LocaleController.getInstance().currentLocale ?: Locale.getDefault())
        val keyFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        val rangeFmt = SimpleDateFormat("d MMM yyyy HH:mm", Locale.getDefault())
        val sb = StringBuilder(64 * 1024)
        sb.append("<!DOCTYPE html><html lang=\"").append(if (rtl) "ar" else "en").append("\" dir=\"").append(if (rtl) "rtl" else "ltr").append("\"><head><meta charset=\"utf-8\">")
        sb.append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
        sb.append("<title>").append(esc(title)).append("</title><style>").append(CSS).append("</style></head><body><div class=\"wrap\">")

        val first = sorted.firstOrNull()?.date ?: 0
        val last = sorted.lastOrNull()?.date ?: 0
        sb.append("<div class=\"head\"><div class=\"ava\" style=\"background:").append(colorFor(session.dialogId)).append("\">").append(esc(initials(title))).append("</div><div><h1>")
            .append(esc(title)).append("</h1><div class=\"meta\">")
        if (first > 0) sb.append(esc(rangeFmt.format(Date(first * 1000L)))).append(" — ").append(esc(rangeFmt.format(Date(last * 1000L)))).append("<br>")
        sb.append(esc(LocaleController.formatString(R.string.InuChatExportHtmlStats, sorted.count { it.action == null }, senders.size)))
        sb.append("<br>").append(esc(LocaleController.getString(R.string.InuChatExportExported))).append(" ")
            .append(esc(SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date()))).append("</div></div></div>")

        sb.append("<div class=\"bar\"><input id=\"q\" type=\"search\" placeholder=\"").append(esc(LocaleController.getString(R.string.Search))).append("\">")
        sb.append("<select id=\"who\"><option value=\"\">").append(esc(LocaleController.getString(R.string.InuChatExportHtmlEveryone))).append("</option>")
        for ((id, name) in senders) sb.append("<option value=\"").append(id).append("\">").append(esc(name)).append("</option>")
        sb.append("</select><input id=\"jump\" type=\"date\"")
        if (first > 0) sb.append(" min=\"").append(keyFmt.format(Date(first * 1000L))).append("\" max=\"").append(keyFmt.format(Date(last * 1000L))).append("\"")
        sb.append("><button id=\"theme\" type=\"button\">◐</button></div>")

        var lastDay = ""
        for (m in sorted) {
            val day = keyFmt.format(Date(m.date * 1000L))
            if (day != lastDay) {
                lastDay = day
                sb.append("<div class=\"day\" id=\"d").append(day).append("\"><span>").append(esc(dayFmt.format(Date(m.date * 1000L)))).append("</span></div>")
            }
            if (m.action != null || m is TLRPC.TL_messageService) {
                sb.append("<div class=\"service\"><span>").append(esc(serviceLabel(m))).append("</span></div>")
                continue
            }
            val fromId = m.from_id?.let { org.telegram.messenger.MessageObject.getPeerId(it) } ?: session.dialogId
            val name = senders[fromId] ?: title
            val color = colorFor(fromId)
            sb.append("<div class=\"row").append(if (m.out) " out" else "").append("\" id=\"m").append(m.id).append("\" data-from=\"").append(fromId).append("\">")
            if (group && !m.out) sb.append("<div class=\"ava s\" style=\"background:").append(color).append("\">").append(esc(initials(name))).append("</div>")
            sb.append("<div class=\"bub\">")
            if (group && !m.out) sb.append("<div class=\"name\" style=\"color:").append(color).append("\">").append(esc(name)).append("</div>")
            m.fwd_from?.let { f ->
                val fwdName = f.from_name?.takeIf { it.isNotEmpty() } ?: f.from_id?.let { ExportPeers.displayName(controller, it) } ?: f.post_author
                if (!fwdName.isNullOrEmpty()) sb.append("<div class=\"fwd\">↪ ").append(esc(fwdName)).append("</div>")
            }
            m.reply_to?.reply_to_msg_id?.takeIf { it != 0 }?.let { rid ->
                val target = byId[rid]
                val who = target?.from_id?.let { senders[org.telegram.messenger.MessageObject.getPeerId(it)] } ?: target?.let { if (it.out) LocaleController.getString(R.string.FromYou) else title }
                val snippet = target?.message?.takeIf { it.isNotEmpty() }?.take(90) ?: target?.let { "📎" } ?: "…"
                sb.append("<a class=\"quote\" href=\"#m").append(rid).append("\"><b>").append(esc(who ?: "")).append("</b><span>").append(esc(snippet)).append("</span></a>")
            }
            if (!m.message.isNullOrEmpty()) sb.append("<div class=\"text\" dir=\"auto\">").append(linkify(esc(m.message))).append("</div>")
            byMessage[m.id]?.let { sb.append(mediaHtml(it, session.options.singleFile)) }
            sb.append("<div class=\"foot\">")
            m.reactions?.results?.forEach { r ->
                val emoji = (r.reaction as? TLRPC.TL_reactionEmoji)?.emoticon ?: if (r.reaction is TLRPC.TL_reactionPaid) "⭐" else "★"
                sb.append("<span class=\"rx\">").append(esc(emoji)).append(" ").append(r.count).append("</span>")
            }
            if (m.edit_date != 0 && !m.edit_hide) sb.append("<span>").append(esc(LocaleController.getString(R.string.EditedMessage))).append("</span>")
            sb.append("<span>").append(timeFmt.format(Date(m.date * 1000L))).append("</span></div></div></div>")
        }
        sb.append("</div><div id=\"lb\"><img alt=\"\"></div><script>").append(JS).append("</script></body></html>")
        return sb.toString()
    }

    // entiny: the page is sealed with aes-gcm under a pbkdf2 key and opened in the browser by webcrypto, nothing is sent anywhere
    internal fun encrypt(page: String, password: String, title: String): String {
        val random = java.security.SecureRandom()
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val iv = ByteArray(12).also { random.nextBytes(it) }
        val spec = javax.crypto.spec.PBEKeySpec(password.toCharArray(), salt, 150_000, 256)
        val keyBytes = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, javax.crypto.spec.SecretKeySpec(keyBytes, "AES"), javax.crypto.spec.GCMParameterSpec(128, iv))
        val sealed = cipher.doFinal(page.toByteArray(Charsets.UTF_8))
        fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
        val prompt = esc(LocaleController.getString(R.string.InuChatExportPasswordPrompt))
        val wrong = esc(LocaleController.getString(R.string.InuChatExportPasswordWrong))
        return "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"><title>" + esc(title) + "</title>" +
            "<style>body{font-family:system-ui,sans-serif;background:#0e1621;color:#e9eef2;display:flex;min-height:100vh;align-items:center;justify-content:center;margin:0}" +
            "form{background:#182533;padding:24px;border-radius:18px;width:min(92vw,360px);text-align:center}input,button{font:inherit;width:100%;padding:12px;border-radius:12px;border:0;margin-top:12px}button{background:#3a8bdd;color:#fff}#e{color:#f88;min-height:1.2em}</style></head>" +
            "<body><form id=\"f\"><div>🔒 " + esc(title) + "</div><input id=\"p\" type=\"password\" placeholder=\"" + prompt + "\" autofocus><button>" + prompt + "</button><div id=\"e\"></div></form>" +
            "<script>var S='" + b64(salt) + "',I='" + b64(iv) + "',D='" + b64(sealed) + "';function u(b){return Uint8Array.from(atob(b),function(c){return c.charCodeAt(0)})}" +
            "document.getElementById('f').onsubmit=async function(ev){ev.preventDefault();try{var k=await crypto.subtle.importKey('raw',new TextEncoder().encode(document.getElementById('p').value),'PBKDF2',false,['deriveKey']);" +
            "var a=await crypto.subtle.deriveKey({name:'PBKDF2',salt:u(S),iterations:150000,hash:'SHA-256'},k,{name:'AES-GCM',length:256},false,['decrypt']);" +
            "var o=await crypto.subtle.decrypt({name:'AES-GCM',iv:u(I)},a,u(D));document.open();document.write(new TextDecoder().decode(o));document.close()}catch(x){document.getElementById('e').textContent='" + wrong + "'}}</script></body></html>"
    }

    private fun mediaHtml(item: ExportItem, single: Boolean): String {
        val label = kindLabel(item.kind)
        if (item.overLimit) {
            return "<div class=\"media\"><span class=\"missing\">$label · over size limit</span></div>"
        }
        if (item.file == null) {
            val why = if (item.failed) "download failed" else "not found"
            return "<div class=\"media\"><span class=\"missing\">$label · $why</span></div>"
        }
        if (single) {
            val inline = if (item.kind == ExportMediaKind.PHOTO || item.kind == ExportMediaKind.STICKER) inlinePreview(item.file) else null
            if (inline != null) return "<div class=\"media\"><img${if (item.kind == ExportMediaKind.STICKER) " class=\"sticker\"" else ""} loading=\"lazy\" src=\"$inline\" alt=\"$label\"></div>"
            return "<div class=\"media\"><div class=\"file\"><i>📎</i><span>$label · ${esc(item.entryName.substringAfterLast('/'))}</span></div></div>"
        }
        val href = item.entryName.split('/').joinToString("/") { esc(Uri.encode(it)) }
        // entiny: viewers opened via content:// can't resolve sibling files and may run no scripts, so images show the inline preview and link to the full file
        val preview = if (item.kind == ExportMediaKind.PHOTO || item.kind == ExportMediaKind.STICKER) inlinePreview(item.file) else null
        val shown = preview ?: href
        if (item.kind == ExportMediaKind.STICKER) {
            return "<div class=\"media\"><img class=\"sticker\" loading=\"lazy\" src=\"$shown\" alt=\"$label\"></div>"
        }
        return when (item.kind) {
            ExportMediaKind.PHOTO ->
                "<div class=\"media\"><a href=\"$href\"><img loading=\"lazy\" src=\"$shown\" alt=\"$label\"></a></div>"
            ExportMediaKind.VIDEO, ExportMediaKind.ROUND ->
                "<div class=\"media\"><video controls preload=\"none\" src=\"$href\"></video></div>"
            ExportMediaKind.VOICE ->
                "<div class=\"media\"><audio controls preload=\"none\" src=\"$href\"></audio></div>"
            else ->
                "<div class=\"media\"><a class=\"file\" href=\"$href\"><i>📎</i><span>$label · ${esc(item.entryName.substringAfterLast('/'))}</span></a></div>"
        }
    }

    private fun inlinePreview(file: File?): String? {
        if (file == null) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= PREVIEW_MAX_SIDE) sample *= 2
            val bitmap = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
            val out = ByteArrayOutputStream()
            val alpha = bitmap.hasAlpha()
            bitmap.compress(if (alpha) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 70, out)
            bitmap.recycle()
            "data:image/${if (alpha) "png" else "jpeg"};base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } catch (e: Throwable) {
            FileLog.e("ChatExportHelper: preview ${file.name}: ${e.message}")
            null
        }
    }

    private fun kindLabel(kind: ExportMediaKind): String = when (kind) {
        ExportMediaKind.PHOTO -> "photo"
        ExportMediaKind.VIDEO -> "video"
        ExportMediaKind.VOICE -> "voice"
        ExportMediaKind.ROUND -> "video message"
        ExportMediaKind.STICKER -> "sticker"
        ExportMediaKind.GIF -> "gif"
        ExportMediaKind.DOCUMENT -> "file"
    }

    private fun serviceLabel(m: TLRPC.Message): String {
        val action = m.action?.javaClass?.simpleName?.removePrefix("TL_") ?: return ""
        return action.replace(Regex("([a-z])([A-Z])"), "$1 $2").lowercase(Locale.getDefault())
    }

    private fun esc(s: String?): String = s
        ?.replace("&", "&amp;")
        ?.replace("<", "&lt;")
        ?.replace(">", "&gt;")
        ?.replace("\"", "&quot;")
        ?: ""
}
