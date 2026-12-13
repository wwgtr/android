package desu.inugram.helpers.chat

import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.ApplicationLoader
import org.telegram.messenger.FileLog
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

// entiny: an open 50k arabic word list (FrequencyWords by Hermit Dave, CC BY-SA 4.0) downloaded once into app storage instead of shipped in the apk, so the app size does not change
object ArabicDictionary {
    private const val SOURCE_50K = "https://raw.githubusercontent.com/hermitdave/FrequencyWords/master/content/2018/ar/ar_50k.txt"
    private const val SOURCE_FULL = "https://raw.githubusercontent.com/hermitdave/FrequencyWords/master/content/2018/ar/ar_full.txt"
    private const val FILE_NAME = "inu_ar_words.txt"
    private const val MIN_WORDS = 10000
    // entiny: the full list is far larger, so it needs a wider cap; the 50k list stays small
    private fun comprehensive(): Boolean = desu.inugram.InuConfig.ARABIC_SPELL_FULL.value
    private fun source(): String = if (comprehensive()) SOURCE_FULL else SOURCE_50K
    private fun maxBytes(): Int = if (comprehensive()) 28 * 1024 * 1024 else 4 * 1024 * 1024
    private const val LETTERS = "ءآأؤإئابةتثجحخدذرزسشصضطظعغفقكلمنهوىي"

    // entiny: arabic keyboard neighbours, so a slip to an adjacent key ranks above a random one-letter change
    private val ADJ: Map<Char, String> = mapOf(
        'ض' to "صش", 'ص' to "ضثس", 'ث' to "صقي", 'ق' to "ثفب", 'ف' to "قغل", 'غ' to "فعا", 'ع' to "غهت", 'ه' to "عخن", 'خ' to "هحم", 'ح' to "خجك", 'ج' to "حدط", 'د' to "جذ", 'ذ' to "د",
        'ش' to "ضس", 'س' to "شصي", 'ي' to "سثب", 'ب' to "يقل", 'ل' to "بفا", 'ا' to "لغت", 'ت' to "اعن", 'ن' to "تهم", 'م' to "نخك", 'ك' to "محط", 'ط' to "كج",
        'ر' to "ىة", 'ز' to "وظ", 'ظ' to "ز", 'و' to "ةز", 'ة' to "رو", 'ى' to "ر",
        'أ' to "إآؤئء", 'إ' to "أآؤئء", 'آ' to "أإؤئء", 'ؤ' to "ئءأإ", 'ئ' to "ؤءأإ", 'ء' to "ؤئأإ",
    )

    private fun adjacent(a: Char, b: Char): Boolean = ADJ[a]?.contains(b) == true

    private val ARABIC_WORD = Regex("^[ء-غف-يٱ-ۓ]{2,24}$")
    private val WORD = Regex("[ء-غف-يٱ-ۓـً-ْٰ]+")
    private val DIACRITICS = Regex("[ً-ْٰ]")

    private val PREFIXES = listOf("فبال", "كبال", "وبال", "وال", "بال", "فال", "كال", "ولل", "فلل", "لل", "ال", "است", "سي", "ست", "سن", "لي", "لن", "لت", "و", "ف", "ب", "ل", "ك", "س")
    private val SUFFIXES = listOf("تمونها", "هما", "كما", "تها", "تهم", "تكم", "تنا", "هم", "هن", "كم", "كن", "نا", "ها", "ات", "ون", "ين", "ان", "تم", "تن", "تين", "تان", "وا", "ية", "ته", "تك", "تي", "ه", "ك", "ي", "ة", "ت", "ا")
    private val CORE_PREFIXES = listOf("وال", "بال", "ال", "و", "ف", "ب", "ل")

    private const val RATIO = 15
    private const val MIN_FREQ = 30

    @Volatile private var words: HashMap<String, Int>? = null
    @Volatile private var shapes: HashMap<String, Array<String>>? = null
    @Volatile private var loading = false
    @Volatile private var downloading = false

    private fun file(): File = File(ApplicationLoader.applicationContext.filesDir, FILE_NAME)

    fun isDownloaded(): Boolean = file().length() > 0

    fun isDownloading(): Boolean = downloading

    // entiny: the first lookup only starts loading in the background; until the list is in memory nothing is flagged
    fun ensureLoaded() {
        if (words != null || loading || !isDownloaded()) return
        loading = true
        Thread {
            try {
                val parsed = parse(file().readText(Charsets.UTF_8))
                if (parsed.size >= MIN_WORDS) {
                    shapes = buildShapes(parsed)
                    words = parsed
                }
            } catch (e: Throwable) {
                FileLog.e(e)
            } finally {
                loading = false
            }
        }.start()
    }

    fun unload() {
        words = null
        shapes = null
    }

    fun download(onDone: (Boolean) -> Unit) {
        if (downloading) return
        downloading = true
        Thread {
            var ok = false
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(source()).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 30000
                    instanceFollowRedirects = true
                }
                if (conn.responseCode == 200) {
                    val text = String(conn.inputStream.use { readCapped(it) }, Charsets.UTF_8)
                    val parsed = parse(text)
                    if (parsed.size >= MIN_WORDS) {
                        val target = file()
                        val part = File(target.path + ".part")
                        part.writeText(text, Charsets.UTF_8)
                        target.delete()
                        if (part.renameTo(target)) {
                            shapes = buildShapes(parsed)
                            words = parsed
                            ok = true
                        } else {
                            part.delete()
                        }
                    }
                }
            } catch (e: Throwable) {
                FileLog.e(e)
            } finally {
                try { conn?.disconnect() } catch (e: Throwable) { FileLog.e(e) }
                downloading = false
            }
            AndroidUtilities.runOnUIThread { onDone(ok) }
        }.start()
    }

    private fun readCapped(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(32 * 1024)
        var total = 0
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            total += n
            if (total > maxBytes()) throw IllegalStateException("dictionary too large")
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    private fun parse(text: String): HashMap<String, Int> {
        val map = HashMap<String, Int>(65536)
        for (line in text.lineSequence()) {
            val sp = line.indexOf(' ')
            if (sp <= 0) continue
            val w = line.substring(0, sp)
            if (!ARABIC_WORD.matches(w)) continue
            val n = line.substring(sp + 1).trim().toIntOrNull() ?: continue
            if (n > (map[w] ?: 0)) map[w] = n
        }
        return map
    }

    // entiny: the letters people mix up fold into one: every hamza seat, madda and bare alif; dad and zaa; taa marbuta and haa; alif maqsura and yaa. words that share a shape differ only in those letters
    private fun shape(w: String): String {
        val sb = StringBuilder(w.length)
        for (c in w) sb.append(
            when (c) {
                'ء', 'آ', 'أ', 'ؤ', 'إ', 'ئ', 'ا' -> 'ا'
                'ظ' -> 'ض'
                'ة' -> 'ه'
                'ى' -> 'ي'
                else -> c
            }
        )
        return sb.toString()
    }

    // entiny: only shapes that can answer something are kept: more than one spelling, or one spelling that differs from its plain shape
    private fun buildShapes(m: HashMap<String, Int>): HashMap<String, Array<String>> {
        val groups = HashMap<String, ArrayList<String>>(m.size)
        for (w in m.keys) groups.getOrPut(shape(w)) { ArrayList(1) }.add(w)
        val out = HashMap<String, Array<String>>(groups.size / 4)
        for ((k, list) in groups) {
            if (list.size == 1 && list[0] == k) continue
            out[k] = list.sortedByDescending { m[it] ?: 0 }.toTypedArray()
        }
        return out
    }

    // entiny: a pronoun haa against a taa marbuta, or yaa against alif maqsura at the very end, are both real words (والده/والدة، علي/على), so a known word is never questioned over that alone
    private fun tailOnly(a: String, b: String): Boolean {
        if (a.length != b.length || a.isEmpty()) return false
        for (i in 0 until a.length - 1) if (a[i] != b[i]) return false
        val x = a.last()
        val y = b.last()
        return (x == 'ه' && y == 'ة') || (x == 'ة' && y == 'ه') || (x == 'ي' && y == 'ى') || (x == 'ى' && y == 'ي')
    }

    // entiny: a lone word that equals its own shape is not stored in the groups, so the shape itself is also tried as a word (ظابط finds ضابط)
    private fun sameShape(m: HashMap<String, Int>, sh: HashMap<String, Array<String>>, core: String): String? {
        val key = shape(core)
        val best = sh[key]?.firstOrNull { it != core } ?: key.takeIf { it != core && m.containsKey(it) } ?: return null
        val bestFreq = m[best] ?: return null
        if (bestFreq < MIN_FREQ) return null
        val own = m[core] ?: return best
        if (tailOnly(core, best)) return null
        return if (bestFreq.toLong() >= own.toLong() * RATIO) best else null
    }

    // entiny: the whole word first, then with a common prefix and/or suffix peeled off so وانا، بالامر، اسئلتهم are matched through their core
    private fun shapeFix(m: HashMap<String, Int>, sh: HashMap<String, Array<String>>, w: String): String? {
        sameShape(m, sh, w)?.let { return it }
        for (p in PREFIXES) {
            if (w.length - p.length < 2 || !w.startsWith(p)) continue
            sameShape(m, sh, w.substring(p.length))?.let { return p + it }
        }
        for (s in SUFFIXES) {
            if (w.length - s.length < 2 || !w.endsWith(s)) continue
            sameShape(m, sh, w.dropLast(s.length))?.let { return it + s }
        }
        for (p in PREFIXES) {
            if (!w.startsWith(p)) continue
            val rest = w.substring(p.length)
            for (s in SUFFIXES) {
                if (rest.length - s.length < 2 || !rest.endsWith(s)) continue
                sameShape(m, sh, rest.dropLast(s.length))?.let { return p + it + s }
            }
        }
        return null
    }

    private fun known(m: HashMap<String, Int>, word: String): Boolean {
        if (m.containsKey(word)) return true
        for (s in SUFFIXES) if (word.length - s.length >= 2 && word.endsWith(s) && m.containsKey(word.dropLast(s.length))) return true
        for (p in PREFIXES) {
            if (word.length - p.length < 2 || !word.startsWith(p)) continue
            val rest = word.substring(p.length)
            if (m.containsKey(rest)) return true
            for (s in SUFFIXES) if (rest.length - s.length >= 2 && rest.endsWith(s) && m.containsKey(rest.dropLast(s.length))) return true
        }
        return false
    }

    // entiny: every spelling one letter away (drop, swap, replace, insert), kept only if it is a real word; an adjacent-key slip is weighted above a random change, then by frequency
    private fun near(m: HashMap<String, Int>, word: String, limit: Int): List<String> {
        val seen = HashSet<String>()
        val scored = ArrayList<Pair<String, Long>>()
        fun consider(c: String, boost: Int) {
            if (c.length >= 2 && c != word && seen.add(c)) m[c]?.let { scored.add(c to it.toLong() * boost) }
        }
        for (i in word.indices) {
            consider(word.removeRange(i, i + 1), 2)
            if (i + 1 < word.length) {
                val a = word.toCharArray()
                val t = a[i]; a[i] = a[i + 1]; a[i + 1] = t
                consider(String(a), 3)
            }
            for (ch in LETTERS) {
                val boost = if (adjacent(word[i], ch)) 6 else 1
                consider(word.substring(0, i) + ch + word.substring(i + 1), boost)
                consider(word.substring(0, i) + ch + word.substring(i), 1)
            }
        }
        for (ch in LETTERS) consider(word + ch, 2)
        return scored.sortedByDescending { it.second }.take(limit).map { it.first }
    }

    // entiny: two mistakes away, tried only when nothing is one away; bounded by removing one letter then searching one away, so double typos (اطفائيه، مستشفيات misspelt twice) still resolve
    private fun near2(m: HashMap<String, Int>, word: String): List<String> {
        if (word.length !in 4..14) return emptyList()
        val best = HashMap<String, Long>()
        for (i in word.indices) {
            for (c in near(m, word.removeRange(i, i + 1), 6)) {
                val f = (m[c] ?: 0).toLong()
                if (f > (best[c] ?: 0)) best[c] = f
            }
        }
        return best.entries.sortedByDescending { it.value }.take(4).map { it.key }
    }

    private fun suggest(m: HashMap<String, Int>, word: String): List<String> {
        val direct = near(m, word, 4)
        if (direct.isNotEmpty()) return direct
        for (p in CORE_PREFIXES) {
            if (word.length - p.length < 3 || !word.startsWith(p)) continue
            val core = near(m, word.substring(p.length), 4)
            if (core.isNotEmpty()) return core.map { p + it }
        }
        return near2(m, word)
    }

    // entiny: only words the offline rules left alone; an unknown word with nothing close (names, slang) stays unmarked rather than nagging
    fun issues(text: String, taken: List<ArabicSpell.Issue>, ignored: Set<String>): List<ArabicSpell.Issue> {
        val m = words ?: run { ensureLoaded(); return emptyList() }
        val out = ArrayList<ArabicSpell.Issue>()
        for (match in WORD.findAll(text)) {
            val start = match.range.first
            val end = match.range.last + 1
            if (taken.any { it.start < end && start < it.end }) continue
            val w = match.value.replace(DIACRITICS, "").replace("ـ", "")
            if (w.length < 2 || w in ignored) continue
            val sh = shapes
            val fixed = if (sh != null) shapeFix(m, sh, w) else null
            if (fixed != null && fixed != w) {
                out.add(ArabicSpell.Issue(start, end, listOf(fixed), false, ArabicSpell.Kind.HAMZA))
                continue
            }
            if (w.length < 3 || known(m, w)) continue
            val suggestions = suggest(m, w)
            if (suggestions.isEmpty()) continue
            out.add(ArabicSpell.Issue(start, end, suggestions, false, ArabicSpell.Kind.DICT))
        }
        return out
    }
}
