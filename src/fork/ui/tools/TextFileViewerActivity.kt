package desu.inugram.ui.tools

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.URLSpan
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import desu.inugram.InuConfig
import desu.inugram.helpers.InuPrefs
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.messenger.Utilities
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.ActionBarMenuItem
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.BackupImageView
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
    sealed class Block {
        class Heading(val level: Int, val text: String) : Block()
        class Paragraph(val text: String) : Block()
        class Code(val text: String, val lang: String) : Block()
        class Quote(val text: String) : Block()
        class ListItem(val marker: String, val depth: Int, val text: String) : Block()
        class Plain(val text: String, val firstLine: Int = 1) : Block()
        object Rule : Block()
        class Note(val text: String) : Block()
        class Table(val rows: List<List<String>>, val align: List<Int>) : Block()
        class Image(val url: String, val alt: String) : Block()
    }

    private val blocks = ArrayList<Block>()
    private val rendered = LruCache<Int, CharSequence>(160)
    private var adapter: RecyclerView.Adapter<RecyclerView.ViewHolder>? = null
    private var listView: RecyclerView? = null
    private var loading: TextView? = null
    private var scale = 1f
    private var query = ""
    private val matches = ArrayList<IntArray>()
    private var current = -1
    private var searchBar: LinearLayout? = null
    private var searchCount: TextView? = null
    private var restored = false
    private var wrap = true
    private var lineNumbers = false
    private var forcedCharset: String? = null
    private var csvAsTable = true
    private var tts: android.speech.tts.TextToSpeech? = null
    private var speaking = false

    private val prefs by lazy { InuPrefs.of("inu_text_viewer") }
    private val positionKey by lazy { "pos_" + (file.absolutePath + file.length()).hashCode() }
    private val markdown get() = isMarkdown(name)

    override fun createView(context: Context): View {
        scale = prefs.getFloat("scale", 1f).coerceIn(MIN_SCALE, MAX_SCALE)
        wrap = prefs.getBoolean("wrap", true)
        lineNumbers = prefs.getBoolean("numbers", false)
        actionBar.setBackButtonImage(R.drawable.ic_ab_back)
        actionBar.setAllowOverlayTitle(true)
        actionBar.setTitle(name)
        actionBar.setSubtitle(AndroidUtilities.formatFileSize(file.length()))
        val menu = actionBar.createMenu()
        menu.addItem(MENU_SEARCH, R.drawable.msg_search).setIsSearchField(true).setActionBarMenuItemSearchListener(object : ActionBarMenuItem.ActionBarMenuItemSearchListener() {
            override fun onTextChanged(editText: EditText) = search(editText.text.toString())
            override fun onSearchCollapse() = search("")
        })
        if (markdown) menu.addItem(MENU_TOC, R.drawable.msg_list)
        val other = menu.addItem(0, R.drawable.ic_ab_other)
        other.addSubItem(MENU_COPY, R.drawable.msg_copy, LocaleController.getString(R.string.InuTextCopyAll))
        other.addSubItem(MENU_SHARE_TEXT, R.drawable.msg_shareout, LocaleController.getString(R.string.InuTextShareText))
        other.addSubItem(MENU_TTS, R.drawable.msg_voice_unmuted, LocaleController.getString(R.string.InuTextReadAloud))
        other.addSubItem(MENU_STATS, R.drawable.msg_stats, LocaleController.getString(R.string.InuTextStats))
        if (!markdown) {
            other.addSubItem(MENU_GOTO, R.drawable.msg_go_up, LocaleController.getString(R.string.InuTextGoToLine))
            other.addSubItem(MENU_WRAP, R.drawable.msg_reorder, LocaleController.getString(R.string.InuTextWrap))
            other.addSubItem(MENU_NUMBERS, R.drawable.msg_list, LocaleController.getString(R.string.InuTextLineNumbers))
            if (isTabular(name)) other.addSubItem(MENU_CSV, R.drawable.msg_photo_text2, LocaleController.getString(R.string.InuTextCsvToggle))
        }
        other.addSubItem(MENU_ENCODING, R.drawable.msg_language, LocaleController.getString(R.string.InuTextEncoding))
        if (markdown) other.addSubItem(MENU_SEND, R.drawable.msg_send, LocaleController.getString(R.string.InuTextSendAsMessage))
        other.addSubItem(MENU_PDF, R.drawable.msg_download, LocaleController.getString(R.string.InuTextExportPdf))
        other.addSubItem(MENU_EDIT, R.drawable.msg_edit, LocaleController.getString(R.string.InuTextEdit))
        other.addSubItem(MENU_ZOOM, R.drawable.msg_zoomin, LocaleController.getString(R.string.InuTextResetZoom))
        other.addSubItem(MENU_OPEN, R.drawable.msg_openin, LocaleController.getString(R.string.InuTextOpenOutside))
        actionBar.setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
            override fun onItemClick(id: Int) {
                when (id) {
                    -1 -> finishFragment()
                    MENU_COPY -> copyAll()
                    MENU_OPEN -> openOutside()
                    MENU_TOC -> showToc()
                    MENU_SEND -> TextFileExport.sendAsMessages(this@TextFileViewerActivity, readSource())
                    MENU_PDF -> TextFileExport.exportPdf(this@TextFileViewerActivity, blocks, name) { render(it) }
                    MENU_EDIT -> presentFragment(TextEditActivity(file, name))
                    MENU_ZOOM -> setScale(1f)
                    MENU_SHARE_TEXT -> shareAll()
                    MENU_TTS -> toggleSpeech()
                    MENU_STATS -> showStats()
                    MENU_GOTO -> goToLine()
                    MENU_WRAP -> { wrap = !wrap; prefs.edit().putBoolean("wrap", wrap).apply(); adapter?.notifyDataSetChanged() }
                    MENU_NUMBERS -> { lineNumbers = !lineNumbers; prefs.edit().putBoolean("numbers", lineNumbers).apply(); rendered.evictAll(); adapter?.notifyDataSetChanged() }
                    MENU_CSV -> { csvAsTable = !csvAsTable; load() }
                    MENU_ENCODING -> chooseEncoding()
                }
            }
        })

        val root = FrameLayout(context)
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite))
        val list = RecyclerView(context)
        listView = list
        list.layoutManager = LinearLayoutManager(context)
        list.setPadding(AndroidUtilities.dp(16f), AndroidUtilities.dp(8f), AndroidUtilities.dp(16f), AndroidUtilities.dp(72f))
        list.clipToPadding = false
        val a = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = blocks.size
            override fun getItemViewType(position: Int) = when (blocks[position]) {
                Block.Rule -> 1
                is Block.Table -> 2
                is Block.Image -> 3
                is Block.Plain -> if (wrap) 5 else 4
                else -> 0
            }

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val v: View = when (viewType) {
                    1 -> RuleView(context)
                    2 -> HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
                    3 -> BackupImageView(context).apply { setRoundRadius(AndroidUtilities.dp(10f)) }
                    4 -> HorizontalScrollView(context).apply {
                        isHorizontalScrollBarEnabled = false
                        addView(plainView(context).apply { setHorizontallyScrolling(true) }, FrameLayout.LayoutParams(-2, -2))
                    }
                    5 -> plainView(context)
                    else -> TextView(context).apply {
                        setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
                        setLinkTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteLinkText))
                        textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                        textAlignment = View.TEXT_ALIGNMENT_TEXT_START
                        movementMethod = LinkMovementMethod.getInstance()
                    }
                }
                v.layoutParams = RecyclerView.LayoutParams(-1, -2)
                return object : RecyclerView.ViewHolder(v) {}
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                when (val v = holder.itemView) {
                    is TextView -> bind(v, position)
                    is HorizontalScrollView -> if (holder.itemViewType == 4) bind(v.getChildAt(0) as TextView, position) else bindTable(v, blocks[position] as Block.Table)
                    is BackupImageView -> bindImage(v, blocks[position] as Block.Image)
                }
            }
        }
        adapter = a
        list.adapter = a
        val detector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                val next = (scale * d.scaleFactor).coerceIn(MIN_SCALE, MAX_SCALE)
                if (kotlin.math.abs(next - scale) > 0.04f) setScale(next)
                return true
            }
        })
        list.addOnItemTouchListener(object : RecyclerView.SimpleOnItemTouchListener() {
            override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                detector.onTouchEvent(e)
                return detector.isInProgress || e.pointerCount > 1
            }
            override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) {
                detector.onTouchEvent(e)
            }
        })
        root.addView(list, LayoutHelper.createFrame(-1, -1f))
        loading = TextView(context).apply {
            text = LocaleController.getString(R.string.Loading)
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText))
            gravity = Gravity.CENTER
        }
        root.addView(loading, LayoutHelper.createFrame(-1, -1f))
        root.addView(buildSearchBar(context), LayoutHelper.createFrame(-2, 44f, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0f, 0f, 0f, 16f))
        fragmentView = root
        load()
        return root
    }

    override fun onPause() {
        super.onPause()
        val lm = listView?.layoutManager as? LinearLayoutManager ?: return
        val pos = lm.findFirstVisibleItemPosition()
        if (pos >= 0) prefs.edit().putInt(positionKey, pos).apply()
    }

    private fun setScale(value: Float) {
        scale = value.coerceIn(MIN_SCALE, MAX_SCALE)
        prefs.edit().putFloat("scale", scale).apply()
        adapter?.notifyDataSetChanged()
    }

    private fun readSource(): String = try {
        readText(file, 4L * 1024 * 1024, forcedCharset)
    } catch (e: Throwable) {
        FileLog.e(e)
        ""
    }

    private fun load() {
        val md = markdown
        Utilities.globalQueue.postRunnable {
            val out = ArrayList<Block>()
            try {
                val size = file.length()
                if (md) {
                    parseMarkdown(readText(file, Long.MAX_VALUE, forcedCharset), out)
                } else {
                    val limit = if (size > PLAIN_LIMIT) PLAIN_PREVIEW else size
                    var text = readText(file, limit, forcedCharset)
                    if (size > PLAIN_LIMIT) out.add(Block.Note(LocaleController.formatString(R.string.InuTextViewerPartial, AndroidUtilities.formatFileSize(limit), AndroidUtilities.formatFileSize(size))))
                    if (ext(name) == "json") prettyJson(text)?.let {
                        text = it
                        out.add(Block.Note(LocaleController.getString(R.string.InuTextJsonFormatted)))
                    }
                    if (isTabular(name) && csvAsTable) tableBlocks(text, if (ext(name) == "tsv") '\t' else csvDelimiter(text), out)
                    else chunkPlain(text, out, codeLang(name))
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
                if (!restored) {
                    restored = true
                    val pos = prefs.getInt(positionKey, 0)
                    if (pos in 1 until blocks.size) (listView?.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(pos, 0)
                }
            }
        }
    }

    private fun bind(tv: TextView, position: Int) {
        val b = blocks[position]
        val dp4 = AndroidUtilities.dp(4f)
        tv.background = null
        tv.typeface = Typeface.DEFAULT
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f * scale)
        tv.setPadding(0, dp4, 0, dp4)
        when (b) {
            is Block.Heading -> {
                tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, scale * when (b.level) { 1 -> 24f; 2 -> 21f; 3 -> 19f; else -> 17f })
                tv.typeface = AndroidUtilities.bold()
                tv.setPadding(0, AndroidUtilities.dp(if (b.level <= 2) 14f else 10f), 0, dp4)
            }
            is Block.Code, is Block.Plain -> {
                tv.typeface = Typeface.MONOSPACE
                tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, scale * if (b is Block.Code) 13.5f else 14f)
                if (b is Block.Code) {
                    tv.background = GradientDrawable().apply {
                        cornerRadius = AndroidUtilities.dp(8f).toFloat()
                        setColor(Theme.multAlpha(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText), 0.12f))
                    }
                    tv.setPadding(AndroidUtilities.dp(10f), AndroidUtilities.dp(8f), AndroidUtilities.dp(10f), AndroidUtilities.dp(8f))
                }
            }
            is Block.Note -> tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f * scale)
            else -> {}
        }
        tv.setTextColor(Theme.getColor(if (b is Block.Note) Theme.key_windowBackgroundWhiteGrayText else Theme.key_windowBackgroundWhiteBlackText))
        val base = rendered.get(position) ?: render(b).also { rendered.put(position, it) }
        tv.text = highlight(base, position)
        if (b !is Block.Plain) tv.setOnLongClickListener { showBlock(b, base); true }
    }

    private fun bindTable(host: HorizontalScrollView, t: Block.Table) {
        host.removeAllViews()
        val ctx = host.context
        val text = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText)
        val line = Theme.getColor(Theme.key_divider)
        val head = Theme.multAlpha(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText), 0.14f)
        val columns = t.rows.maxOf { it.size }
        val paint = android.text.TextPaint().apply { textSize = AndroidUtilities.dp(14f * scale).toFloat() }
        val widths = IntArray(columns) { c ->
            val longest = t.rows.maxOf { r -> paint.measureText(r.getOrNull(c).orEmpty()) }
            (longest.toInt() + AndroidUtilities.dp(20f)).coerceIn(AndroidUtilities.dp(56f), AndroidUtilities.dp(280f))
        }
        val table = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = AndroidUtilities.dp(8f).toFloat()
                setStroke(AndroidUtilities.dp(1f), line)
            }
            setPadding(1, 1, 1, 1)
        }
        t.rows.forEachIndexed { r, row ->
            val rowView = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                if (r == 0) setBackgroundColor(head)
            }
            for (c in 0 until columns) {
                rowView.addView(TextView(ctx).apply {
                    this.text = inline(row.getOrNull(c).orEmpty())
                    setTextColor(text)
                    setLinkTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteLinkText))
                    setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f * scale)
                    if (r == 0) typeface = AndroidUtilities.bold()
                    textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                    gravity = when (t.align.getOrNull(c)) { 1 -> Gravity.CENTER_HORIZONTAL; 2 -> Gravity.END; else -> Gravity.START } or Gravity.CENTER_VERTICAL
                    setPadding(AndroidUtilities.dp(8f), AndroidUtilities.dp(6f), AndroidUtilities.dp(8f), AndroidUtilities.dp(6f))
                    movementMethod = LinkMovementMethod.getInstance()
                }, LinearLayout.LayoutParams(widths[c], -1))
                if (c < columns - 1) rowView.addView(View(ctx).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(1, -1))
            }
            table.addView(rowView, LinearLayout.LayoutParams(-2, -2))
            if (r < t.rows.size - 1) table.addView(View(ctx).apply { setBackgroundColor(line) }, LinearLayout.LayoutParams(-1, 1))
        }
        host.addView(table, FrameLayout.LayoutParams(-2, -2).apply { topMargin = AndroidUtilities.dp(6f); bottomMargin = AndroidUtilities.dp(6f) })
    }

    // entiny: remote images load through telegram's own loader; a relative path is looked up next to the file
    private fun bindImage(view: BackupImageView, img: Block.Image) {
        val h = AndroidUtilities.dp(220f * scale.coerceAtMost(1.4f))
        view.layoutParams = RecyclerView.LayoutParams(-1, h).apply { topMargin = AndroidUtilities.dp(6f); bottomMargin = AndroidUtilities.dp(6f) }
        view.imageReceiver.setAspectFit(true)
        val local = if (!img.url.startsWith("http")) File(file.parentFile, img.url).takeIf { it.exists() }?.absolutePath else null
        view.setImage(local ?: img.url, null, null)
        view.contentDescription = img.alt
    }

    private fun showBlock(b: Block, text: CharSequence) {
        val ctx = parentActivity ?: return
        val plain = if (b is Block.Code) b.text else text.toString()
        val tv = TextView(ctx).apply {
            this.text = text
            setTextIsSelectable(true)
            setTextColor(Theme.getColor(Theme.key_dialogTextBlack))
            textSize = 15f
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            if (b is Block.Code || b is Block.Plain) typeface = Typeface.MONOSPACE
            setPadding(AndroidUtilities.dp(22f), AndroidUtilities.dp(6f), AndroidUtilities.dp(22f), AndroidUtilities.dp(6f))
        }
        AlertDialog.Builder(ctx, resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuTextSelect))
            .setView(ScrollView(ctx).apply { addView(tv) })
            .setPositiveButton(LocaleController.getString(R.string.InuTextCopyBlock)) { _, _ ->
                AndroidUtilities.addToClipboard(plain)
                BulletinFactory.of(this).createCopyBulletin(LocaleController.getString(R.string.TextCopied)).show()
            }
            .setNeutralButton(LocaleController.getString(R.string.InuTextShare)) { _, _ -> shareText(plain) }
            .setNegativeButton(LocaleController.getString(R.string.Close), null)
            .show()
    }

    // ---- plain text tools

    // entiny: plain blocks use the system's own selection; the menu gets share, send to a chat and find in file next to copy
    private fun plainView(context: Context): TextView = TextView(context).apply {
        setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG
        textAlignment = View.TEXT_ALIGNMENT_TEXT_START
        setTextIsSelectable(true)
        layoutParams = RecyclerView.LayoutParams(-1, -2)
        customSelectionActionModeCallback = object : android.view.ActionMode.Callback {
            override fun onCreateActionMode(mode: android.view.ActionMode, menu: android.view.Menu): Boolean {
                menu.add(0, ACTION_SHARE, 1, LocaleController.getString(R.string.InuTextShare))
                menu.add(0, ACTION_SEND, 2, LocaleController.getString(R.string.InuTextSendToChat))
                menu.add(0, ACTION_FIND, 3, LocaleController.getString(R.string.InuTextFindInFile))
                return true
            }
            override fun onPrepareActionMode(mode: android.view.ActionMode, menu: android.view.Menu) = false
            override fun onActionItemClicked(mode: android.view.ActionMode, item: android.view.MenuItem): Boolean {
                val sel = text.subSequence(selectionStart.coerceAtLeast(0), selectionEnd.coerceAtLeast(0)).toString()
                when (item.itemId) {
                    ACTION_SHARE -> shareText(sel)
                    ACTION_SEND -> TextFileExport.sendPlain(this@TextFileViewerActivity, sel)
                    ACTION_FIND -> search(sel.take(80))
                    else -> return false
                }
                mode.finish()
                return true
            }
            override fun onDestroyActionMode(mode: android.view.ActionMode) {}
        }
    }

    private fun numbered(text: CharSequence, first: Int): CharSequence {
        val sb = SpannableStringBuilder(text)
        val color = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText)
        val digits = (first + text.count { it == '\n' }).toString().length
        var start = 0
        var n = first
        while (start <= sb.length) {
            val end = sb.indexOf('\n', start).let { if (it < 0) sb.length else it }
            sb.setSpan(LineNumberSpan(n, digits, color), start, end, Spanned.SPAN_INCLUSIVE_EXCLUSIVE)
            n++
            if (end >= sb.length) break
            start = end + 1
        }
        return sb
    }

    private class LineNumberSpan(private val n: Int, private val digits: Int, private val color: Int) : LeadingMarginSpan {
        override fun getLeadingMargin(first: Boolean) = AndroidUtilities.dp(12f) + (digits * AndroidUtilities.dp(8f))
        override fun drawLeadingMargin(c: Canvas, p: Paint, x: Int, dir: Int, top: Int, baseline: Int, bottom: Int, text: CharSequence, start: Int, end: Int, first: Boolean, layout: Layout) {
            if (!first || (text is Spanned && text.getSpanStart(this) != start)) return
            val old = p.color
            val oldSize = p.textSize
            p.color = color
            p.textSize = oldSize * 0.85f
            val label = n.toString()
            val w = p.measureText(label)
            val margin = getLeadingMargin(true)
            val xPos = if (dir > 0) x + margin - AndroidUtilities.dp(10f) - w else (x - margin + AndroidUtilities.dp(10f)).toFloat()
            c.drawText(label, xPos, baseline.toFloat(), p)
            p.color = old
            p.textSize = oldSize
        }
    }

    private fun shareText(text: String) {
        val ctx = parentActivity ?: return
        try {
            val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(android.content.Intent.EXTRA_TEXT, text)
            }
            ctx.startActivity(android.content.Intent.createChooser(intent, LocaleController.getString(R.string.InuTextShare)))
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    // entiny: big files go out as the file itself, the share sheet chokes on huge text extras
    private fun shareAll() {
        val text = readSource()
        if (text.length <= 100_000) shareText(text)
        else desu.inugram.helpers.tools.MetadataCleanHelper.share(this, listOf(file))
    }

    private fun showStats() {
        val ctx = parentActivity ?: return
        Utilities.globalQueue.postRunnable {
            val text = readSource()
            val lines = if (text.isEmpty()) 0 else text.count { it == '\n' } + 1
            val words = Regex("\\S+").findAll(text).count()
            val chars = text.length
            val noSpaces = text.count { !it.isWhitespace() }
            val arabic = text.count { it in '\u0600'..'\u06FF' }
            val minutes = (words / 200.0).let { if (it < 1) 1 else kotlin.math.ceil(it).toInt() }
            AndroidUtilities.runOnUIThread {
                AlertDialog.Builder(ctx, resourceProvider)
                    .setTitle(LocaleController.getString(R.string.InuTextStats))
                    .setMessage(LocaleController.formatString(R.string.InuTextStatsBody, lines, words, chars, noSpaces, minutes, AndroidUtilities.formatFileSize(file.length())) +
                        if (arabic > chars / 4) "\n" + LocaleController.getString(R.string.InuTextStatsArabic) else "")
                    .setPositiveButton(LocaleController.getString(R.string.OK), null)
                    .show()
            }
        }
    }

    private fun goToLine() {
        desu.inugram.ui.showInputDialog(this, LocaleController.getString(R.string.InuTextGoToLine), "1", inputType = android.text.InputType.TYPE_CLASS_NUMBER) { text ->
            val target = text.trim().toIntOrNull() ?: return@showInputDialog false
            val index = blocks.indexOfLast { it is Block.Plain && it.firstLine <= target }
            if (index < 0) return@showInputDialog false
            (listView?.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(index, 0)
            val b = blocks[index] as Block.Plain
            if (target > b.firstLine) {
                query = ""
                val view = (listView?.layoutManager as? LinearLayoutManager)
                listView?.post {
                    val holder = listView?.findViewHolderForAdapterPosition(index)?.itemView
                    val tv = (holder as? TextView) ?: ((holder as? HorizontalScrollView)?.getChildAt(0) as? TextView)
                    val layout = tv?.layout ?: return@post
                    var offset = 0
                    repeat(target - b.firstLine) { offset = b.text.indexOf('\n', offset).let { if (it < 0) offset else it + 1 } }
                    view?.scrollToPositionWithOffset(index, -layout.getLineTop(layout.getLineForOffset(offset.coerceAtMost(tv.text.length))))
                }
            }
            true
        }
    }

    private fun chooseEncoding() {
        val ctx = parentActivity ?: return
        val options = listOf(null, "UTF-8", "windows-1256", "ISO-8859-6", "UTF-16", "windows-1252")
        val labels = options.map { (it ?: LocaleController.getString(R.string.InuTextEncodingAuto)) as CharSequence }.toTypedArray()
        AlertDialog.Builder(ctx, resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuTextEncoding))
            .setItems(labels) { _, which ->
                forcedCharset = options[which]
                loading?.visibility = View.VISIBLE
                load()
            }
            .show()
    }

    // entiny: read aloud with the phone's own voice, from the block on screen, arabic or english picked per block
    private fun toggleSpeech() {
        if (speaking) {
            stopSpeech()
            return
        }
        val ctx = parentActivity ?: return
        val start = (listView?.layoutManager as? LinearLayoutManager)?.findFirstVisibleItemPosition()?.coerceAtLeast(0) ?: 0
        val queue = blocks.drop(start).map { render(it).toString() }.filter { it.isNotBlank() }
        if (queue.isEmpty()) return
        speaking = true
        tts = android.speech.tts.TextToSpeech(ctx.applicationContext) { status ->
            val engine = tts ?: return@TextToSpeech
            if (status != android.speech.tts.TextToSpeech.SUCCESS) {
                AndroidUtilities.runOnUIThread { stopSpeech(); BulletinFactory.of(this).createErrorBulletin(LocaleController.getString(R.string.InuTextTtsFailed)).show() }
                return@TextToSpeech
            }
            var first = true
            for ((i, text) in queue.withIndex()) {
                val arabic = text.count { it in '\u0600'..'\u06FF' } > text.length / 5
                engine.setLanguage(if (arabic) java.util.Locale("ar") else java.util.Locale.ENGLISH)
                for (piece in text.chunked(3500)) {
                    engine.speak(piece, if (first) android.speech.tts.TextToSpeech.QUEUE_FLUSH else android.speech.tts.TextToSpeech.QUEUE_ADD, null, "b$i")
                    first = false
                }
                if (i > 400) break
            }
        }
        BulletinFactory.of(this).createSimpleBulletin(R.raw.voip_invite, LocaleController.getString(R.string.InuTextTtsStarted)).show()
    }

    private fun stopSpeech() {
        speaking = false
        runCatching { tts?.stop(); tts?.shutdown() }
        tts = null
    }

    override fun onFragmentDestroy() {
        stopSpeech()
        super.onFragmentDestroy()
    }

    private fun prettyJson(text: String): String? {
        val t = text.trim()
        if (t.length > 3_000_000 || t.take(4000).count { it == '\n' } > 3) return null
        return runCatching {
            when {
                t.startsWith("{") -> org.json.JSONObject(t).toString(2)
                t.startsWith("[") -> org.json.JSONArray(t).toString(2)
                else -> null
            }
        }.getOrNull()?.replace("\\/", "/")
    }

    private fun csvDelimiter(text: String): Char {
        val head = text.take(4000).substringBefore('\n')
        return listOf(',', ';', '\t', '|').maxByOrNull { d -> head.count { it == d } } ?: ','
    }

    // entiny: csv and tsv become tables of 200 rows each; quoted cells with commas and doubled quotes are kept whole
    private fun tableBlocks(text: String, delimiter: Char, out: ArrayList<Block>) {
        val rows = ArrayList<List<String>>()
        var header: List<String>? = null
        var cell = StringBuilder()
        var row = ArrayList<String>()
        var quoted = false
        var i = 0
        fun endRow() {
            row.add(cell.toString()); cell = StringBuilder()
            if (row.any { it.isNotBlank() }) {
                if (header == null) header = row else rows.add(row)
            }
            row = ArrayList()
            if (rows.size == 200) {
                out.add(Block.Table(listOf(header!!) + rows, emptyList()))
                rows.clear()
            }
        }
        while (i < text.length && out.size < 2000) {
            val c = text[i]
            when {
                quoted && c == '"' && i + 1 < text.length && text[i + 1] == '"' -> { cell.append('"'); i++ }
                c == '"' -> quoted = !quoted
                !quoted && c == delimiter -> { row.add(cell.toString()); cell = StringBuilder() }
                !quoted && c == '\n' -> endRow()
                c == '\r' -> {}
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) endRow()
        val h = header ?: return chunkPlain(text, out, "")
        if (rows.isNotEmpty() || out.isEmpty()) out.add(Block.Table(listOf(h) + rows, emptyList()))
    }

    // ---- search

    private fun buildSearchBar(context: Context): View {
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Theme.createRoundRectDrawable(AndroidUtilities.dp(22f), Theme.getColor(Theme.key_actionBarDefault))
            setPadding(AndroidUtilities.dp(14f), 0, AndroidUtilities.dp(6f), 0)
            visibility = View.GONE
            elevation = AndroidUtilities.dp(3f).toFloat()
        }
        val count = TextView(context).apply {
            setTextColor(Theme.getColor(Theme.key_actionBarDefaultTitle))
            textSize = 14f
            typeface = AndroidUtilities.bold()
        }
        bar.addView(count, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = AndroidUtilities.dp(6f) })
        for ((icon, step) in listOf(R.drawable.msg_go_up to -1, R.drawable.msg_go_down to 1)) {
            bar.addView(ImageView(context).apply {
                setImageResource(icon)
                setColorFilter(Theme.getColor(Theme.key_actionBarDefaultIcon))
                scaleType = ImageView.ScaleType.CENTER
                setOnClickListener { jump(step) }
            }, LinearLayout.LayoutParams(AndroidUtilities.dp(40f), AndroidUtilities.dp(44f)))
        }
        searchBar = bar
        searchCount = count
        return bar
    }

    private fun search(text: String) {
        query = text.trim()
        matches.clear()
        current = -1
        if (query.length >= 2) {
            blocks.forEachIndexed { i, b ->
                val plain = (rendered.get(i) ?: render(b)).toString()
                var at = plain.indexOf(query, ignoreCase = true)
                while (at >= 0 && matches.size < 5000) {
                    matches.add(intArrayOf(i, at))
                    at = plain.indexOf(query, at + query.length, ignoreCase = true)
                }
            }
        }
        searchBar?.visibility = if (query.length >= 2) View.VISIBLE else View.GONE
        if (matches.isNotEmpty()) jump(1) else updateCount()
        adapter?.notifyDataSetChanged()
    }

    private fun jump(step: Int) {
        if (matches.isEmpty()) return
        current = (current + step + matches.size) % matches.size
        updateCount()
        (listView?.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(matches[current][0], AndroidUtilities.dp(80f))
        adapter?.notifyDataSetChanged()
    }

    private fun updateCount() {
        searchCount?.text = if (matches.isEmpty()) LocaleController.getString(R.string.InuTextNoMatches) else "${current + 1} / ${matches.size}"
    }

    private fun highlight(base: CharSequence, position: Int): CharSequence {
        if (query.length < 2) return base
        val plain = base.toString()
        if (!plain.contains(query, ignoreCase = true)) return base
        val sb = SpannableStringBuilder(base)
        val soft = Theme.multAlpha(0xFFFFC107.toInt(), 0.45f)
        val strong = 0xFFFF9800.toInt()
        val active = matches.getOrNull(current)?.takeIf { it[0] == position }?.get(1)
        var at = plain.indexOf(query, ignoreCase = true)
        while (at >= 0) {
            sb.setSpan(BackgroundColorSpan(if (at == active) strong else soft), at, at + query.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            at = plain.indexOf(query, at + query.length, ignoreCase = true)
        }
        return sb
    }

    // ---- table of contents

    private fun showToc() {
        val ctx = parentActivity ?: return
        val heads = blocks.withIndex().filter { it.value is Block.Heading }
        if (heads.isEmpty()) {
            BulletinFactory.of(this).createErrorBulletin(LocaleController.getString(R.string.InuTextNoHeadings)).show()
            return
        }
        val labels = heads.map { (_, b) ->
            val h = b as Block.Heading
            ("    ".repeat((h.level - 1).coerceAtMost(4)) + inline(h.text).toString()) as CharSequence
        }.toTypedArray()
        AlertDialog.Builder(ctx, resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuTextToc))
            .setItems(labels) { _, which ->
                (listView?.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(heads[which].index, 0)
            }
            .setNegativeButton(LocaleController.getString(R.string.Close), null)
            .show()
    }

    // ---- rendering

    fun render(b: Block): CharSequence = when (b) {
        is Block.Heading -> inline(b.text)
        is Block.Paragraph -> inline(b.text)
        is Block.Code -> CodeHighlighter.highlight(b.text, b.lang)
        is Block.Plain -> {
            val text = if (b.text.length < 60_000) CodeHighlighter.highlight(b.text, codeLang(name)) else b.text
            if (lineNumbers) numbered(text, b.firstLine) else text
        }
        is Block.Note -> b.text
        is Block.Quote -> SpannableStringBuilder(inline(b.text)).apply {
            setSpan(QuoteMargin(Theme.getColor(Theme.key_windowBackgroundWhiteLinkText)), 0, length, Spanned.SPAN_INCLUSIVE_EXCLUSIVE)
        }
        is Block.ListItem -> SpannableStringBuilder().apply {
            val checkbox = b.marker == "☑" || b.marker == "☐"
            val s = length
            append(b.marker)
            if (checkbox) {
                setSpan(ForegroundColorSpan(if (b.marker == "☑") 0xFF34C759.toInt() else Theme.getColor(Theme.key_windowBackgroundWhiteGrayText)), s, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(StyleSpan(Typeface.BOLD), s, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            append("  ")
            val t = length
            append(inline(b.text))
            if (b.marker == "☑") setSpan(StrikethroughSpan(), t, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(LeadingMarginSpan.Standard(AndroidUtilities.dp(14f) * b.depth, AndroidUtilities.dp(14f) * b.depth + AndroidUtilities.dp(18f)), 0, length, Spanned.SPAN_INCLUSIVE_EXCLUSIVE)
        }
        is Block.Table -> b.rows.joinToString("\n") { it.joinToString("  |  ") }
        is Block.Image -> b.alt.ifBlank { b.url }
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
                        if (url.isNotEmpty() && !url.startsWith("#")) sb.setSpan(URLSpan(url), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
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
        val imageLine = Regex("^!\\[([^\\]]*)]\\(\\s*([^)\\s]+)[^)]*\\)$")
        val htmlImage = Regex("^<img[^>]*src=[\"']([^\"']+)[\"'][^>]*>$", RegexOption.IGNORE_CASE)
        var i = 0
        while (i < lines.size) {
            val raw = lines[i].trimEnd('\r')
            val line = raw.trimStart()
            when {
                line.startsWith("```") || line.startsWith("~~~") -> {
                    flush()
                    val fence = line.take(3)
                    val lang = line.drop(3).trim().substringBefore(' ').lowercase()
                    val code = StringBuilder()
                    i++
                    while (i < lines.size && !lines[i].trimStart().startsWith(fence)) {
                        code.append(lines[i].trimEnd('\r')).append('\n')
                        if (code.length > 6000) { out.add(Block.Code(code.toString().trimEnd(), lang)); code.setLength(0) }
                        i++
                    }
                    if (code.isNotEmpty()) out.add(Block.Code(code.toString().trimEnd(), lang))
                }
                imageLine.matches(line.trim()) -> {
                    flush()
                    val m = imageLine.find(line.trim())!!
                    out.add(Block.Image(m.groupValues[2], m.groupValues[1]))
                }
                htmlImage.matches(line.trim()) -> {
                    flush()
                    out.add(Block.Image(htmlImage.find(line.trim())!!.groupValues[1], ""))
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
                    val rows = ArrayList<List<String>>()
                    var align: List<Int> = emptyList()
                    while (i < lines.size && lines[i].trimStart().startsWith("|")) {
                        val row = lines[i].trim()
                        val cells = splitRow(row)
                        if (Regex("^\\|?\\s*:?-{2,}").containsMatchIn(row)) {
                            align = cells.map { c -> val t = c.trim(); when { t.startsWith(":") && t.endsWith(":") -> 1; t.endsWith(":") -> 2; else -> 0 } }
                        } else rows.add(cells)
                        i++
                        if (rows.size >= 400) break
                    }
                    if (rows.isNotEmpty()) out.add(Block.Table(rows, align))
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

    private fun splitRow(row: String): List<String> {
        val cells = ArrayList<String>()
        val cur = StringBuilder()
        var i = 0
        val body = row.removePrefix("|").let { if (it.endsWith("|") && !it.endsWith("\\|")) it.dropLast(1) else it }
        while (i < body.length) {
            val c = body[i]
            if (c == '\\' && i + 1 < body.length && body[i + 1] == '|') { cur.append('|'); i += 2; continue }
            if (c == '|') { cells.add(cur.toString().trim()); cur.setLength(0) } else cur.append(c)
            i++
        }
        cells.add(cur.toString().trim())
        return cells
    }

    private fun chunkPlain(text: String, out: ArrayList<Block>, lang: String) {
        var start = 0
        var line = 1
        while (start < text.length) {
            var end = minOf(text.length, start + 4000)
            if (end < text.length) {
                val nl = text.lastIndexOf('\n', end)
                if (nl > start + 1000) end = nl + 1
            }
            out.add(Block.Plain(text.substring(start, end).trimEnd('\n'), line))
            line += text.substring(start, end).count { it == '\n' }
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

    class QuoteMargin(private val color: Int) : LeadingMarginSpan {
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
        private const val MENU_SEARCH = 3
        private const val MENU_TOC = 4
        private const val MENU_SEND = 5
        private const val MENU_PDF = 6
        private const val MENU_EDIT = 7
        private const val MENU_ZOOM = 8
        private const val MENU_SHARE_TEXT = 9
        private const val MENU_TTS = 10
        private const val MENU_STATS = 11
        private const val MENU_GOTO = 12
        private const val MENU_WRAP = 13
        private const val MENU_NUMBERS = 14
        private const val MENU_CSV = 15
        private const val MENU_ENCODING = 16
        private const val ACTION_SHARE = 0x7001
        private const val ACTION_SEND = 0x7002
        private const val ACTION_FIND = 0x7003
        private const val PLAIN_LIMIT = 3L * 1024 * 1024
        private const val PLAIN_PREVIEW = 256L * 1024
        private const val MIN_SCALE = 0.75f
        private const val MAX_SCALE = 2.2f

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
        private fun isTabular(name: String) = ext(name) == "csv" || ext(name) == "tsv"

        private fun codeLang(name: String): String = when (val e = ext(name)) {
            "txt", "text", "csv", "tsv", "srt", "vtt", "lrc", "nfo", "m3u", "env", "properties" -> ""
            else -> e
        }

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
        fun readText(file: File, limit: Long, forced: String? = null): String {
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
            if (forced != null) runCatching { Charset.forName(forced) }.getOrNull()?.let { return String(bytes, it).removePrefix("\uFEFF") }
            if (bytes.size >= 2 && ((bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) || (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()))) return String(bytes, Charsets.UTF_16).removePrefix("\uFEFF")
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
