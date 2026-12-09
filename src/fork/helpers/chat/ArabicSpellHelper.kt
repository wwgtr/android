package desu.inugram.helpers.chat

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.text.style.CharacterStyle
import android.text.style.UpdateAppearance
import android.view.textservice.SentenceSuggestionsInfo
import android.view.textservice.SpellCheckerSession
import android.view.textservice.SuggestionsInfo
import android.view.textservice.TextInfo
import android.view.textservice.TextServicesManager
import android.widget.EditText
import android.widget.PopupMenu
import desu.inugram.InuConfig
import desu.inugram.helpers.InuPrefs
import desu.inugram.helpers.ai.AiComposeHelper
import org.telegram.messenger.FileLog
import org.telegram.messenger.LocaleController
import org.telegram.messenger.R
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.Components.BulletinFactory
import java.util.Locale
import java.util.WeakHashMap

// entiny: arabic spelling in the message field: mistakes get a red underline while typing, a tap on one offers the fixes, a proofread sheet fixes the sure ones at once or asks the ai editor's provider, and sure fixes can be applied on send
object ArabicSpellHelper {
    private const val DEBOUNCE_MS = 350L
    private const val MARK_COLOR = 0xFFE53935.toInt()
    private val prefs by lazy { InuPrefs.of("inugram_spell") }
    private val states = WeakHashMap<EditText, State>()
    private val main = Handler(Looper.getMainLooper())

    class Mark(val issue: ArabicSpell.Issue) : CharacterStyle(), UpdateAppearance {
        override fun updateDrawState(tp: TextPaint) {
            tp.isUnderlineText = true
            tp.color = MARK_COLOR
        }
    }

    private class State(val edit: EditText) {
        var session: SpellCheckerSession? = null
        var sessionTried = false
        var dictText: String? = null
        var dict: List<ArabicSpell.Issue> = emptyList()
        var lastPopup = -1
        val run = Runnable { try { mark(this) } catch (e: Throwable) { FileLog.e(e) } }
    }

    fun ignored(): Set<String> = prefs.getStringSet("ignored", emptySet()) ?: emptySet()

    private fun ignore(word: String) {
        val next = HashSet(ignored())
        next.add(word)
        prefs.edit().putStringSet("ignored", next).apply()
    }

    private fun state(edit: EditText): State = states.getOrPut(edit) {
        State(edit).also { st ->
            edit.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    try {
                        main.removeCallbacks(st.run)
                        if (InuConfig.ARABIC_SPELL.value) main.postDelayed(st.run, DEBOUNCE_MS) else clear(st.edit.text)
                    } catch (e: Throwable) {
                        FileLog.e(e)
                    }
                }
            })
        }
    }

    // entiny: the field reports selection changes from inside its own constructor, before its listener list exists; nothing is attached until it is on screen, and nothing here may ever break opening a chat
    @JvmStatic
    fun onSelection(edit: EditText?, start: Int, end: Int) {
        if (edit == null || !edit.isAttachedToWindow) return
        try {
            if (!InuConfig.ARABIC_SPELL.value) return
            selection(edit, start, end)
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    private fun selection(edit: EditText, start: Int, end: Int) {
        val st = state(edit)
        if (start != end) return
        val text = edit.text ?: return
        val mark = text.getSpans(start, start, Mark::class.java).firstOrNull { text.getSpanStart(it) < start && start < text.getSpanEnd(it) }
        if (mark == null) {
            st.lastPopup = -1
            return
        }
        val s = text.getSpanStart(mark)
        if (st.lastPopup == s) return
        st.lastPopup = s
        main.post { popup(st, mark) }
    }

    @JvmStatic
    fun beforeSend(edit: EditText?) {
        val text = edit?.text ?: return
        try { clear(text) } catch (e: Throwable) { FileLog.e(e) }
        if (InuConfig.ARABIC_SPELL_AUTOFIX.value && ArabicSpell.hasArabic(text)) {
            try {
                ArabicSpell.applySure(text, ignored())
            } catch (e: Throwable) {
                FileLog.e(e)
            }
        }
    }

    private fun clear(text: Editable?) {
        text ?: return
        for (m in text.getSpans(0, text.length, Mark::class.java)) text.removeSpan(m)
    }

    private fun mark(st: State) {
        val text = st.edit.text ?: return
        clear(text)
        if (!ArabicSpell.hasArabic(text) || text.length > 4000) return
        val cursor = st.edit.selectionEnd
        val issues = ArrayList(ArabicSpell.check(text, ignored()))
        val snapshot = text.toString()
        if (st.dictText != null) {
            for (d in st.dict) {
                if (d.end > snapshot.length || st.dictText!!.length < d.end) continue
                if (snapshot.substring(d.start, d.end) != st.dictText!!.substring(d.start, d.end)) continue
                if (issues.none { it.start < d.end && d.start < it.end }) issues.add(d)
            }
        }
        for (issue in issues) {
            if (issue.end == cursor && issue.kind != ArabicSpell.Kind.PUNCT && issue.kind != ArabicSpell.Kind.SPACE) continue
            text.setSpan(Mark(issue), issue.start, issue.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (InuConfig.ARABIC_SPELL_SYSTEM.value && st.dictText != snapshot) askSystem(st, snapshot)
    }

    // entiny: the phone's own spell checker (gboard and others) adds dictionary words the rules cannot know; if it flags most words it has no arabic dictionary and is ignored
    private fun askSystem(st: State, snapshot: String) {
        val session = st.session ?: run {
            if (st.sessionTried) return
            st.sessionTried = true
            val created: SpellCheckerSession? = try {
                val tsm = st.edit.context.getSystemService(Context.TEXT_SERVICES_MANAGER_SERVICE) as? TextServicesManager ?: return
                @Suppress("DEPRECATION")
                tsm.newSpellCheckerSession(null, Locale("ar"), object : SpellCheckerSession.SpellCheckerSessionListener {
                    override fun onGetSuggestions(results: Array<out SuggestionsInfo>?) = Unit
                    override fun onGetSentenceSuggestions(results: Array<out SentenceSuggestionsInfo>?) {
                        val asked = st.dictText ?: return
                        val found = ArrayList<ArabicSpell.Issue>()
                        results?.forEach { info ->
                            for (i in 0 until info.suggestionsCount) {
                                val s = info.getSuggestionsInfoAt(i) ?: continue
                                if (s.suggestionsAttributes and SuggestionsInfo.RESULT_ATTR_LOOKS_LIKE_TYPO == 0) continue
                                val start = info.getOffsetAt(i)
                                val end = start + info.getLengthAt(i)
                                if (start < 0 || end > asked.length || start >= end) continue
                                if (!ArabicSpell.hasArabic(asked.substring(start, end))) continue
                                val words = (0 until s.suggestionsCount).mapNotNull { s.getSuggestionAt(it) }.filter { ArabicSpell.hasArabic(it) }
                                found.add(ArabicSpell.Issue(start, end, words, false, ArabicSpell.Kind.DICT))
                            }
                        }
                        val total = Regex("[ء-ي]+").findAll(asked).count()
                        val reliable = total == 0 || found.size * 10 <= total * 6
                        main.post {
                            if (st.dictText != asked) return@post
                            st.dict = if (reliable) found.filter { asked.substring(it.start, it.end) !in ignored() } else emptyList()
                            if (st.edit.text?.toString() == asked) mark(st)
                        }
                    }
                }, false)
            } catch (e: Throwable) {
                FileLog.e(e)
                null
            }
            st.session = created
            created ?: return
        }
        st.dictText = snapshot
        st.dict = emptyList()
        try {
            session.getSentenceSuggestions(arrayOf(TextInfo(snapshot)), 5)
        } catch (e: Throwable) {
            FileLog.e(e)
        }
    }

    private fun popup(st: State, mark: Mark) {
        val edit = st.edit
        val text = edit.text ?: return
        val start = text.getSpanStart(mark)
        val end = text.getSpanEnd(mark)
        if (start < 0 || end <= start) return
        val word = text.substring(start, end)
        val menu = PopupMenu(edit.context, edit)
        val options = mark.issue.suggestions.filter { it != word }.take(5)
        options.forEachIndexed { i, s -> menu.menu.add(0, i, i, if (s.isBlank()) "⌫" else s) }
        menu.menu.add(0, 100, 100, LocaleController.getString(R.string.InuSpellIgnore))
        menu.menu.add(0, 101, 101, LocaleController.getString(R.string.InuSpellFixAll))
        menu.setOnMenuItemClickListener { item ->
            val now = edit.text ?: return@setOnMenuItemClickListener true
            val s = now.getSpanStart(mark)
            val e = now.getSpanEnd(mark)
            when (item.itemId) {
                100 -> {
                    ignore(word)
                    mark(st)
                }
                101 -> ArabicSpell.applySure(now, ignored())
                else -> if (s >= 0 && e > s) {
                    val replacement = options.getOrNull(item.itemId) ?: return@setOnMenuItemClickListener true
                    now.replace(s, e, replacement)
                    edit.setSelection((s + replacement.length).coerceAtMost(now.length))
                }
            }
            true
        }
        menu.setOnDismissListener { st.lastPopup = -1 }
        menu.show()
    }

    // ---- proofread sheet

    @JvmStatic
    fun canProofread(edit: EditText?): Boolean = InuConfig.ARABIC_SPELL.value && !edit?.text.isNullOrBlank()

    @JvmStatic
    fun proofread(fragment: BaseFragment, edit: EditText) {
        val context = fragment.parentActivity ?: return
        val text = edit.text ?: return
        val issues = ArabicSpell.check(text, ignored())
        val sure = issues.count { it.sure }
        val hints = issues.size - sure
        val ai = AiComposeHelper.endpointFor(AiComposeHelper.Feature.EDITOR)
        val message = if (issues.isEmpty()) LocaleController.getString(R.string.InuSpellNone)
        else LocaleController.formatString(R.string.InuSpellSummary, sure, hints)
        val builder = AlertDialog.Builder(context, fragment.resourceProvider)
            .setTitle(LocaleController.getString(R.string.InuSpellProofread))
            .setMessage(message)
        if (sure > 0) builder.setPositiveButton(LocaleController.formatString(R.string.InuSpellFixSure, sure)) { _, _ ->
            val n = ArabicSpell.applySure(text, ignored())
            BulletinFactory.of(fragment).createSimpleBulletin(R.raw.done, LocaleController.formatString(R.string.InuSpellFixed, n)).show()
        }
        if (ai != null) builder.setNeutralButton(LocaleController.getString(R.string.InuSpellAi)) { _, _ -> askAi(fragment, edit) }
        builder.setNegativeButton(LocaleController.getString(R.string.Cancel), null)
        builder.show()
    }

    private const val AI_PROMPT = "You are a careful Arabic proofreader. Fix spelling (hamza forms, taa marbuta, alif maqsura), grammar and punctuation in the user's text. Keep the meaning, tone, dialect words, names, emojis and line breaks. Do not rephrase, translate or add anything. Return only the corrected text."

    private fun askAi(fragment: BaseFragment, edit: EditText) {
        val context = fragment.parentActivity ?: return
        val endpoint = AiComposeHelper.endpointFor(AiComposeHelper.Feature.EDITOR) ?: return
        val original = edit.text?.toString() ?: return
        val progress = AlertDialog(context, AlertDialog.ALERT_TYPE_SPINNER)
        progress.showDelayed(200)
        AiComposeHelper.request(endpoint, AI_PROMPT, original, answerOnly = true, temperature = 0.2f) { result, error ->
            progress.dismiss()
            val fixed = result?.trim()?.removeSurrounding("\"")?.trim()
            if (fixed.isNullOrEmpty()) {
                BulletinFactory.of(fragment).createErrorBulletin(error ?: LocaleController.getString(R.string.InuSpellAiFailed)).show()
                return@request
            }
            if (fixed == original.trim()) {
                BulletinFactory.of(fragment).createSimpleBulletin(R.raw.done, LocaleController.getString(R.string.InuSpellNone)).show()
                return@request
            }
            AlertDialog.Builder(context, fragment.resourceProvider)
                .setTitle(LocaleController.getString(R.string.InuSpellAiResult))
                .setMessage(diff(original, fixed))
                .setPositiveButton(LocaleController.getString(R.string.InuSpellReplace)) { _, _ ->
                    if (edit.text?.toString() == original) {
                        edit.setText(fixed)
                        edit.setSelection(edit.text?.length ?: 0)
                    }
                }
                .setNegativeButton(LocaleController.getString(R.string.Cancel), null)
                .show()
        }
    }

    // entiny: the corrected text with every changed word highlighted, from a word-level longest common subsequence
    private fun diff(old: String, new: String): CharSequence {
        val a = old.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val b = new.split(Regex("(?<=\\s)|(?=\\s)"))
        val bw = b.filter { it.isNotBlank() }
        if (a.size > 600 || bw.size > 600) return new
        val dp = Array(a.size + 1) { IntArray(bw.size + 1) }
        for (i in a.indices.reversed()) for (j in bw.indices.reversed()) {
            dp[i][j] = if (a[i] == bw[j]) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
        }
        val same = BooleanArray(bw.size)
        var i = 0
        var j = 0
        while (i < a.size && j < bw.size) {
            when {
                a[i] == bw[j] -> { same[j] = true; i++; j++ }
                dp[i + 1][j] >= dp[i][j + 1] -> i++
                else -> j++
            }
        }
        val out = SpannableStringBuilder()
        var w = 0
        for (token in b) {
            if (token.isBlank()) {
                out.append(token)
                continue
            }
            val st = out.length
            out.append(token)
            if (!same[w]) out.setSpan(BackgroundColorSpan(0x5534C759), st, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            w++
        }
        return out
    }
}
