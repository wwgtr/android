package desu.inugram.ui.tools

import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.graphics.Typeface
import desu.inugram.helpers.tools.MetadataCleanHelper
import desu.inugram.helpers.tools.MetadataCleaner
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.MediaDataController
import org.telegram.messenger.R
import org.telegram.messenger.SendMessagesHelper
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.DialogsActivity
import java.io.File

// entiny: the viewer's outputs: markdown turned into formatted telegram messages, and a pdf drawn page by page with the same text
object TextFileExport {
    private const val MESSAGE_LIMIT = 3800

    // ---- telegram messages

    // entiny: headings become bold lines, lists get bullets, tables go in a code block; telegram's own parser then turns **, __, ~~, ` and links into entities
    fun toTelegram(markdown: String): String {
        val out = StringBuilder()
        var inFence = false
        var inTable = false
        for (raw in markdown.split('\n')) {
            val line = raw.trimEnd('\r')
            val t = line.trimStart()
            if (t.startsWith("```") || t.startsWith("~~~")) {
                if (inTable) { out.append("```\n"); inTable = false }
                inFence = !inFence
                out.append(if (inFence) "```" + t.drop(3).trim() else "```").append('\n')
                continue
            }
            if (inFence) { out.append(line).append('\n'); continue }
            if (t.startsWith("|")) {
                if (Regex("^\\|?\\s*:?-{2,}").containsMatchIn(t)) continue
                if (!inTable) { out.append("```\n"); inTable = true }
                out.append(t.trim('|').split('|').joinToString(" | ") { it.trim() }).append('\n')
                continue
            } else if (inTable) { out.append("```\n"); inTable = false }
            val heading = Regex("^(#{1,6})\\s+(.*)$").find(t)
            val bullet = Regex("^[-*+]\\s+(\\[[ xX]]\\s+)?(.*)$").find(t)
            when {
                heading != null -> out.append("**").append(heading.groupValues[2].trimEnd('#').trim()).append("**\n")
                Regex("^(\\*\\s*){3,}$|^(-\\s*){3,}$|^(_\\s*){3,}$").matches(t) -> out.append("──────────\n")
                bullet != null -> {
                    val box = bullet.groupValues[1]
                    val mark = when { box.isEmpty() -> "•"; box.contains('x', true) -> "☑"; else -> "☐" }
                    out.append("  ".repeat(((line.length - t.length) / 2).coerceAtMost(4))).append(mark).append(' ').append(bullet.groupValues[2]).append('\n')
                }
                t.startsWith(">") -> out.append("▎ ").append(t.removePrefix(">").trimStart()).append('\n')
                else -> out.append(line.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")).append('\n')
            }
        }
        if (inFence || inTable) out.append("```\n")
        return out.toString().replace(Regex("\n{3,}"), "\n\n").trim()
    }

    // entiny: split on blank lines, then lines, so a message never cuts a paragraph or a code block in half unless it alone is too long
    fun chunks(text: String): List<String> {
        val parts = ArrayList<String>()
        val cur = StringBuilder()
        var fenceOpen = false
        for (para in text.split("\n\n")) {
            val fences = Regex("```").findAll(para).count()
            if (cur.isNotEmpty() && cur.length + para.length + 2 > MESSAGE_LIMIT && !fenceOpen) {
                parts.add(cur.toString()); cur.setLength(0)
            }
            if (para.length > MESSAGE_LIMIT) {
                for (line in para.split('\n')) {
                    if (cur.length + line.length + 1 > MESSAGE_LIMIT && cur.isNotEmpty()) {
                        if (fenceOpen) cur.append("\n```")
                        parts.add(cur.toString()); cur.setLength(0)
                        if (fenceOpen) cur.append("```\n")
                    }
                    if (line.startsWith("```")) fenceOpen = !fenceOpen
                    cur.append(line.take(MESSAGE_LIMIT)).append('\n')
                }
            } else {
                if (cur.isNotEmpty()) cur.append("\n\n")
                cur.append(para)
                if (fences % 2 == 1) fenceOpen = !fenceOpen
            }
        }
        if (cur.isNotBlank()) parts.add(cur.toString())
        return parts.map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun sendAsMessages(fragment: BaseFragment, markdown: String) {
        if (markdown.isBlank()) return
        val parts = chunks(toTelegram(markdown))
        val context = fragment.parentActivity ?: return
        AlertDialog.Builder(context, fragment.resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuTextSendAsMessage))
            .setMessage(LocaleController.formatString(R.string.InuTextSendInfo, parts.size))
            .setPositiveButton(LocaleController.getString(R.string.InuTextChooseChat)) { _, _ -> pick(fragment, parts) }
            .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
            .show()
    }

    // entiny: selected plain text goes out as it is, split at line ends when longer than one message
    fun sendPlain(fragment: BaseFragment, text: String) {
        if (text.isBlank()) return
        val parts = ArrayList<String>()
        val cur = StringBuilder()
        for (line in text.split('\n')) {
            if (cur.length + line.length + 1 > MESSAGE_LIMIT && cur.isNotEmpty()) { parts.add(cur.toString()); cur.setLength(0) }
            cur.append(line.take(MESSAGE_LIMIT)).append('\n')
        }
        if (cur.isNotBlank()) parts.add(cur.toString())
        pick(fragment, parts.map { it.trimEnd() }, plain = true)
    }

    private fun pick(fragment: BaseFragment, parts: List<String>, plain: Boolean = false) {
        val args = Bundle().apply {
            putBoolean("onlySelect", true)
            putInt("dialogsType", DialogsActivity.DIALOGS_TYPE_FORWARD)
            putBoolean("canSelectTopics", false)
        }
        val picker = DialogsActivity(args)
        picker.setDelegate { activity, dids, _, _, _, _, _, _ ->
            val account = fragment.currentAccount
            for (key in dids) {
                for (part in parts) {
                    val holder = arrayOf<CharSequence>(part)
                    val entities = if (plain) null else MediaDataController.getInstance(account).getEntities(holder, true)
                    val params = SendMessagesHelper.SendMessageParams.of(holder[0].toString(), key.dialogId, null, null, null, false, entities, null, null, true, 0, 0, null, false)
                    SendMessagesHelper.getInstance(account).sendMessage(params)
                }
            }
            activity.finishFragment()
            BulletinFactory.of(fragment).createSimpleBulletin(R.raw.forward, LocaleController.getString(R.string.InuTextSent)).show()
            true
        }
        fragment.presentFragment(picker)
    }

    // ---- pdf

    fun exportPdf(fragment: BaseFragment, blocks: List<TextFileViewerActivity.Block>, name: String, render: (TextFileViewerActivity.Block) -> CharSequence) {
        val context = fragment.parentActivity ?: return
        val progress = AlertDialog(context, AlertDialog.ALERT_TYPE_SPINNER)
        progress.setCanCancel(false)
        progress.show()
        val snapshot = blocks.map { it to render(it) }
        Thread {
            val out = File(MetadataCleaner.workDir(), name.substringBeforeLast('.') + ".pdf")
            val ok = try {
                writePdf(snapshot, out)
            } catch (e: Throwable) {
                FileLog.e(e)
                false
            }
            AndroidUtilities.runOnUIThread {
                runCatching { progress.dismiss() }
                if (!ok) {
                    BulletinFactory.of(fragment).createErrorBulletin(LocaleController.getString(R.string.InuTextPdfFailed)).show()
                    return@runOnUIThread
                }
                AlertDialog.Builder(context, fragment.resourceProvider)
                    .setTitle(LocaleController.getString(R.string.InuTextExportPdf))
                    .setItems(arrayOf<CharSequence>(LocaleController.getString(R.string.InuMetaSave), LocaleController.getString(R.string.InuMetaShare))) { _, which ->
                        if (which == 0) MetadataCleanHelper.save(fragment, listOf(out), "application/pdf") else MetadataCleanHelper.share(fragment, listOf(out))
                    }
                    .show()
            }
        }.start()
    }

    private fun writePdf(blocks: List<Pair<TextFileViewerActivity.Block, CharSequence>>, out: File): Boolean {
        val pageW = 595
        val pageH = 842
        val margin = 48
        val width = pageW - margin * 2
        val doc = PdfDocument()
        var pageNo = 1
        var page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNo).create())
        var y = margin.toFloat()
        val rule = android.graphics.Paint().apply { color = 0xFFCCCCCC.toInt(); strokeWidth = 1f }
        fun newPage() {
            doc.finishPage(page)
            pageNo++
            page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNo).create())
            y = margin.toFloat()
        }
        for ((block, text) in blocks) {
            if (block === TextFileViewerActivity.Block.Rule) {
                if (y + 16 > pageH - margin) newPage()
                page.canvas.drawLine(margin.toFloat(), y + 8, (pageW - margin).toFloat(), y + 8, rule)
                y += 16
                continue
            }
            val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF111111.toInt()
                textSize = when (block) {
                    is TextFileViewerActivity.Block.Heading -> when (block.level) { 1 -> 20f; 2 -> 17f; 3 -> 15f; else -> 13f }
                    is TextFileViewerActivity.Block.Code, is TextFileViewerActivity.Block.Plain, is TextFileViewerActivity.Block.Table -> 9.5f
                    else -> 11f
                }
                typeface = when (block) {
                    is TextFileViewerActivity.Block.Heading -> Typeface.DEFAULT_BOLD
                    is TextFileViewerActivity.Block.Code, is TextFileViewerActivity.Block.Plain, is TextFileViewerActivity.Block.Table -> Typeface.MONOSPACE
                    else -> Typeface.DEFAULT
                }
            }
            val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setTextDirection(TextDirectionHeuristics.FIRSTSTRONG_LTR)
                .setLineSpacing(0f, 1.15f)
                .build()
            val gap = if (block is TextFileViewerActivity.Block.Heading) 10f else 6f
            y += gap
            var line = 0
            while (line < layout.lineCount) {
                if (y + (layout.getLineBottom(line) - layout.getLineTop(line)) > pageH - margin) newPage()
                val room = pageH - margin - y
                var last = line
                while (last + 1 < layout.lineCount && layout.getLineBottom(last + 1) - layout.getLineTop(line) <= room) last++
                val top = layout.getLineTop(line).toFloat()
                val bottom = layout.getLineBottom(last).toFloat()
                val c = page.canvas
                c.save()
                c.translate(margin.toFloat(), y - top)
                c.clipRect(0f, top, width.toFloat(), bottom)
                layout.draw(c)
                c.restore()
                y += bottom - top
                line = last + 1
            }
            y += gap
        }
        doc.finishPage(page)
        out.outputStream().use { doc.writeTo(it) }
        doc.close()
        return out.length() > 0
    }
}
