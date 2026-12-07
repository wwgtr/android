package desu.inugram.ui.tools

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.method.LinkMovementMethod
import android.text.style.AbsoluteSizeSpan
import android.text.style.BackgroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.URLSpan
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import desu.inugram.InuConfig
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BulletinFactory
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.LaunchActivity
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

// entiny: markdown and plain text open inside the app; markdown is split into blocks rendered only when they scroll into view, so any size opens without freezing
class TextFileViewerActivity(private val file: File, private val name: String) : BaseFragment() {
    private sealed class Block {
        class Heading(val level: Int, val text: String) : Block()
        class Paragraph(val text: String) : Block()
        class Code(val text: String) : Block()
        class Quote(val text: String) : Block()
        class ListItem(val marker: String, val depth: Int, val text: String) : Block()
        class Plain(val text: String) : Block()
        object Rule : Block()
        class Note(val text: String) : Block()
    }

    private val blocks = ArrayList<Block>()
    private val rendered = LruCache<Int, CharSequence>(160)
    private var adapter: RecyclerView.Adapter<RecyclerView.ViewHolder>? = null
    private var loading: TextView? = null

    override fun createView(context: Context): View {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back)
        actionBar.setAllowOverlayTitle(true)
        actionBar.setTitle(name)
        actionBar.setSubtitle(AndroidUtilities.formatFileSize(file.length()))
        val menu = actionBar.createMenu()
        menu.addItem(MENU_COPY, R.drawable.msg_copy)
        menu.addItem(MENU_OPEN, R.drawable.msg_openin)
        actionBar.setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
            override fun onItemClick(id: Int) {
                when (id) {
                    -1 -> finishFragment()
                    MENU_COPY -> copyAll()
                    MENU_OPEN -> openOutside()
                }
            }
        })

        val root = FrameLayout(context)
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite))
        val list = RecyclerView(context)
        list.layoutManager = LinearLayoutManager(context)
        list.setPadding(AndroidUtilities.dp(16f), AndroidUtilities.dp(8f), AndroidUtilities.dp(16f), AndroidUtilities.dp(24f))
        list.clipToPadding = false
        val a = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = blocks.size
            override fun getItemViewType(position: Int) = if (blocks[position] === Block.Rule) 1 else 0
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val v: View = if (viewType == 1) RuleView(context) else TextView(context).apply {
                    setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
                    setLinkTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteLinkText))
                    textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                    movementMethod = LinkMovementMethod.getInstance()
                    setOnLongClickListener {
                        AndroidUtilities.addToClipboard(text.toString())
                        BulletinFactory.of(this@TextFileViewerActivity).createCopyBulletin(LocaleController.getString(R.string.TextCopied)).show()
                        true
                    }
                }
                v.layoutParams = RecyclerView.LayoutParams(-1, -2)
                return object : RecyclerView.ViewHolder(v) {}
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val tv = holder.itemView as? TextView ?: return
                bind(tv, position)
            }
        }
        adapter = a
        list.adapter = a
        root.addView(list, LayoutHelper.createFrame(-1, -1f))
        loading = TextView(context).apply {
            text = LocaleController.getString(R.string.Loading)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
            gravity = Gravity.CENTER
        }
        root.addView(loading, LayoutHelper.createFrame(-1, -1f))
        fragmentView = root
        load()
        return root
    }

    private fun load() {
        val markdown = isMarkdown(name)
        Utilities.globalQueue.postRunnable {
            val out = ArrayList<Block>()
            try {
                val size = file.length()
                if (markdown) {
                    parseMarkdown(readText(file, Long.MAX_VALUE), out)
                } else {
                    val limit = if (size > PLAIN_LIMIT) PLAIN_PREVIEW else size
                    val text = readText(file, limit)
                    if (size > PLAIN_LIMIT) out.add(Block.Note(LocaleController.formatString(R.string.InuTextViewerPartial, AndroidUtilities.formatFileSize(limit), AndroidUtilities.formatFileSize(size))))
                    chunkPlain(text, out)
                }
            } catch (e: Throwable) {
                FileLog.e(e)
                out.add(Block.Note(LocaleController.getString(R.string.InuTextViewerFailed)))
            }
            AndroidUtilities.runOnUIThread {
                blocks.clear()
                blocks.addAll(out)
                rendered.evictAll()
                loading?.visibility = View.GONE
                adapter?.notifyDataSetChanged()
            }
        }
    }

    private fun bind(tv: TextView, position: Int) {
        val b = blocks[position]
        val dp4 = AndroidUtilities.dp(4f)
        tv.background = null
        tv.typeface = Typeface.DEFAULT
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
        tv.setPadding(0, dp4, 0, dp4)
        tv.setTextIsSelectable(false)
        when (b) {
            is Block.Heading -> {
                tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, when (b.level) { 1 -> 24f; 2 -> 21f; 3 -> 19f; else -> 17f })
                tv.typeface = AndroidUtilities.bold()
                tv.setPadding(0, AndroidUtilities.dp(if (b.level <= 2) 14f else 10f), 0, dp4)
            }
            is Block.Code, is Block.Plain -> {
                tv.typeface = Typeface.MONOSPACE
                tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (b is Block.Code) 13.5f else 14f)
                if (b is Block.Code) {
                    tv.background = GradientDrawable().apply {
                        cornerRadius = AndroidUtilities.dp(8f).toFloat()
                        setColor(Theme.multAlpha(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText), 0.12f))
                    }
                    tv.setPadding(AndroidUtilities.dp(10f), AndroidUtilities.dp(8f), AndroidUtilities.dp(10f), AndroidUtilities.dp(8f))
                }
            }
            is Block.Note -> {
                tv.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
                tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
            }
            else -> {}
        }
        if (b !is Block.Note) tv.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
        tv.text = rendered.get(position) ?: render(b).also { rendered.put(position, it) }
    }

    private fun render(b: Block): CharSequence = when (b) {
        is Block.Heading -> inline(b.text)
        is Block.Paragraph -> inline(b.text)
        is Block.Code -> b.text
        is Block.Plain -> b.text
        is Block.Note -> b.text
        is Block.Quote -> SpannableStringBuilder(inline(b.text)).apply {
            setSpan(QuoteMargin(Theme.getColor(Theme.key_windowBackgroundWhiteLinkText)), 0, length, Spanned.SPAN_INCLUSIVE_EXCLUSIVE)
        }
        is Block.ListItem -> SpannableStringBuilder().apply {
            append(b.marker).append("  ").append(inline(b.text))
            setSpan(LeadingMarginSpan.Standard(AndroidUtilities.dp(14f) * b.depth, AndroidUtilities.dp(14f) * b.depth + AndroidUtilities.dp(18f)), 0, length, Spanned.SPAN_INCLUSIVE_EXCLUSIVE)
        }
        Block.Rule -> ""
    }

    private fun inline(src: String): CharSequence {
        val sb = SpannableStringBuilder()
        var i = 0
        val codeBg = Theme.multAlpha(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText), 0.18f)
        while (i < src.length) {
            val c = src[i]
            if (c == '\\' && i + 1 < src.length && "\\`*_{}[]()#+-.!~|>".indexOf(src[i + 1]) >= 0) {
                sb.append(src[i + 1]); i += 2; continue
            }
            if (c == '`') {
                val end = src.indexOf('`', i + 1)
                if (end > i) {
                    val s = sb.length
                    sb.append(src, i + 1, end)
                    sb.setSpan(TypefaceSpan("monospace"), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(BackgroundColorSpan(codeBg), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    i = end + 1; continue
                }
            }
            if ((c == '!' && i + 1 < src.length && src[i + 1] == '[') || c == '[') {
                val open = if (c == '!') i + 1 else i
                val close = src.indexOf(']', open + 1)
                if (close > open && close + 1 < src.length && src[close + 1] == '(') {
                    val end = src.indexOf(')', close + 2)
                    if (end > close) {
                        val label = src.substring(open + 1, close).ifBlank { src.substring(close + 2, end) }
                        val url = src.substring(close + 2, end).trim().substringBefore(' ')
                        val s = sb.length
                        sb.append(inline(label))
                        if (url.isNotEmpty()) sb.setSpan(URLSpan(url), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        i = end + 1; continue
                    }
                }
            }
            val pair = when {
                src.startsWith("**", i) -> "**"
                src.startsWith("__", i) -> "__"
                src.startsWith("~~", i) -> "~~"
                c == '*' || c == '_' -> c.toString()
                else -> null
            }
            if (pair != null) {
                val end = src.indexOf(pair, i + pair.length)
                val wordish = pair == "_" && i > 0 && src[i - 1].isLetterOrDigit()
                if (end > i + pair.length && !wordish) {
                    val s = sb.length
                    sb.append(inline(src.substring(i + pair.length, end)))
                    val span: Any = when (pair) {
                        "**", "__" -> StyleSpan(Typeface.BOLD)
                        "~~" -> StrikethroughSpan()
                        else -> StyleSpan(Typeface.ITALIC)
                    }
                    sb.setSpan(span, s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    i = end + pair.length; continue
                }
            }
            if (src.startsWith("http://", i) || src.startsWith("https://", i)) {
                var end = i
                while (end < src.length && !src[end].isWhitespace() && src[end] != ')' && src[end] != ']') end++
                val s = sb.length
                sb.append(src, i, end)
                sb.setSpan(URLSpan(src.substring(i, end)), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                i = end; continue
            }
            if (c == '<') {
                val end = src.indexOf('>', i)
                if (end > i && end - i < 40 && Regex("^</?(br|b|i|u|p|div|span|sup|sub|details|summary|img[^>]*)/?>$", RegexOption.IGNORE_CASE).matches(src.substring(i, end + 1))) {
                    if (src.substring(i, end + 1).lowercase().startsWith("<br")) sb.append('\n')
                    i = end + 1; continue
                }
            }
            sb.append(c)
            i++
        }
        return sb
    }

    private fun parseMarkdown(text: String, out: ArrayList<Block>) {
        val lines = text.split('\n')
        val para = StringBuilder()
        fun flush() {
            if (para.isNotBlank()) out.add(Block.Paragraph(para.toString().trim()))
            para.setLength(0)
        }
        var i = 0
        while (i < lines.size) {
            val raw = lines[i].trimEnd('\r')
            val line = raw.trimStart()
            when {
                line.startsWith("```") || line.startsWith("~~~") -> {
                    flush()
                    val fence = line.take(3)
                    val code = StringBuilder()
                    i++
                    while (i < lines.size && !lines[i].trimStart().startsWith(fence)) {
                        code.append(lines[i].trimEnd('\r')).append('\n')
                        if (code.length > 6000) { out.add(Block.Code(code.toString().trimEnd())); code.setLength(0) }
                        i++
                    }
                    if (code.isNotEmpty()) out.add(Block.Code(code.toString().trimEnd()))
                }
                Regex("^#{1,6}\\s").containsMatchIn(line) -> {
                    flush()
                    val level = line.takeWhile { it == '#' }.length
                    out.add(Block.Heading(level, line.drop(level).trim().trimEnd('#').trim()))
                }
                Regex("^(\\*\\s*){3,}$|^(-\\s*){3,}$|^(_\\s*){3,}$").matches(line) -> { flush(); out.add(Block.Rule) }
                line.startsWith(">") -> {
                    flush()
                    val q = StringBuilder()
                    while (i < lines.size && lines[i].trimStart().startsWith(">")) {
                        q.append(lines[i].trimStart().removePrefix(">").trimStart()).append('\n')
                        i++
                    }
                    out.add(Block.Quote(q.toString().trim()))
                    continue
                }
                Regex("^([-*+]|\\d{1,9}[.)])\\s+").containsMatchIn(line) -> {
                    flush()
                    val depth = (raw.length - line.length) / 2
                    val m = Regex("^([-*+]|\\d{1,9}[.)])\\s+(\\[[ xX]]\\s+)?").find(line)!!
                    val marker = when {
                        m.groupValues[2].isNotEmpty() -> if (m.groupValues[2].contains('x', true)) "☑" else "☐"
                        m.groupValues[1].first().isDigit() -> m.groupValues[1]
                        else -> "•"
                    }
                    out.add(Block.ListItem(marker, depth.coerceAtMost(6), line.substring(m.range.last + 1)))
                }
                line.startsWith("|") -> {
                    flush()
                    val t = StringBuilder()
                    while (i < lines.size && lines[i].trimStart().startsWith("|")) {
                        val row = lines[i].trim()
                        if (!Regex("^\\|?\\s*:?-{2,}").containsMatchIn(row)) t.append(row).append('\n')
                        i++
                    }
                    out.add(Block.Code(t.toString().trimEnd()))
                    continue
                }
                line.isEmpty() -> flush()
                else -> {
                    if (para.isNotEmpty()) para.append(if (raw.endsWith("  ")) "\n" else " ")
                    para.append(line)
                    if (para.length > 4000) flush()
                }
            }
            i++
        }
        flush()
    }

    private fun chunkPlain(text: String, out: ArrayList<Block>) {
        var start = 0
        while (start < text.length) {
            var end = minOf(text.length, start + 4000)
            if (end < text.length) {
                val nl = text.lastIndexOf('\n', end)
                if (nl > start + 1000) end = nl + 1
            }
            out.add(Block.Plain(text.substring(start, end).trimEnd('\n')))
            start = end
        }
        if (out.isEmpty()) out.add(Block.Plain(""))
    }

    private fun copyAll() {
        val all = blocks.joinToString("\n") { b -> render(b).toString() }
        if (all.length > 1_000_000) {
            BulletinFactory.of(this).createErrorBulletin(LocaleController.getString(R.string.InuTextViewerTooBig)).show()
            return
        }
        AndroidUtilities.addToClipboard(all)
        BulletinFactory.of(this).createCopyBulletin(LocaleController.getString(R.string.TextCopied)).show()
    }

    private fun openOutside() {
        val activity = parentActivity ?: return
        bypass = true
        try {
            AndroidUtilities.openForView(file, name, null, activity, null, false)
        } finally {
            bypass = false
        }
    }

    private class RuleView(context: Context) : View(context) {
        private val paint = Paint().apply { color = Theme.getColor(Theme.key_divider) }
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), AndroidUtilities.dp(17f))
        override fun onDraw(canvas: Canvas) = canvas.drawRect(0f, AndroidUtilities.dp(8f).toFloat(), width.toFloat(), AndroidUtilities.dp(9f).toFloat(), paint)
    }

    private class QuoteMargin(private val color: Int) : LeadingMarginSpan {
        override fun getLeadingMargin(first: Boolean) = AndroidUtilities.dp(14f)
        override fun drawLeadingMargin(c: Canvas, p: Paint, x: Int, dir: Int, top: Int, baseline: Int, bottom: Int, text: CharSequence, start: Int, end: Int, first: Boolean, layout: Layout) {
            val old = p.color
            val style = p.style
            p.color = color
            p.style = Paint.Style.FILL
            val w = AndroidUtilities.dp(3f)
            if (dir > 0) c.drawRect(x.toFloat(), top.toFloat(), (x + w).toFloat(), bottom.toFloat(), p)
            else c.drawRect((x - w).toFloat(), top.toFloat(), x.toFloat(), bottom.toFloat(), p)
            p.color = old
            p.style = style
        }
    }

    companion object {
        private const val MENU_COPY = 1
        private const val MENU_OPEN = 2
        private const val PLAIN_LIMIT = 3L * 1024 * 1024
        private const val PLAIN_PREVIEW = 256L * 1024

        @Volatile
        private var bypass = false

        private val MARKDOWN = setOf("md", "markdown", "mdown", "mkd")
        private val PLAIN = setOf(
            "txt", "text", "log", "csv", "tsv", "json", "xml", "yaml", "yml", "ini", "cfg", "conf", "toml", "properties", "env",
            "kt", "kts", "java", "py", "js", "ts", "c", "h", "cpp", "hpp", "cs", "go", "rs", "rb", "php", "sh", "bat", "ps1", "sql",
            "html", "htm", "css", "gradle", "srt", "vtt", "lrc", "nfo", "diff", "patch", "lua", "swift", "dart", "m3u",
        )

        private fun ext(name: String) = name.substringAfterLast('.', "").lowercase()
        fun isMarkdown(name: String) = ext(name) in MARKDOWN

        // entiny: called from the stock file opener; returns true when the viewer took the file
        @JvmStatic
        fun open(file: File?, name: String?, activity: Activity?): Boolean {
            if (bypass || !InuConfig.IN_APP_TEXT_VIEWER.value || file == null || !file.isFile) return false
            val fileName = name ?: file.name
            val e = ext(fileName)
            if (e !in MARKDOWN && e !in PLAIN) return false
            val fragment = (activity as? LaunchActivity)?.let { LaunchActivity.getLastFragment() } ?: LaunchActivity.getSafeLastFragment() ?: return false
            AndroidUtilities.runOnUIThread { fragment.presentFragment(TextFileViewerActivity(file, fileName)) }
            return true
        }

        // entiny: utf-8 first, arabic windows-1256 when the bytes are not valid utf-8
        fun readText(file: File, limit: Long): String {
            val size = minOf(file.length(), limit).coerceAtMost(Int.MAX_VALUE.toLong() - 16).toInt()
            val bytes = ByteArray(size)
            FileInputStream(file).use { input ->
                var read = 0
                while (read < size) {
                    val n = input.read(bytes, read, size - read)
                    if (n < 0) break
                    read += n
                }
            }
            val start = if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) 3 else 0
            val utf8 = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            var probeEnd = minOf(bytes.size, start + 65536)
            if (probeEnd < bytes.size) while (probeEnd > start && (bytes[probeEnd].toInt() and 0xC0) == 0x80) probeEnd--
            val probe = ByteBuffer.wrap(bytes, start, probeEnd - start)
            val valid = runCatching { utf8.decode(probe); true }.getOrDefault(false)
            val charset = if (valid) Charsets.UTF_8 else runCatching { Charset.forName("windows-1256") }.getOrDefault(Charsets.ISO_8859_1)
            return String(bytes, start, bytes.size - start, charset)
        }
    }
}
