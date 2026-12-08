package desu.inugram.helpers.chat

// entiny: offline arabic spelling rules. "sure" fixes are the ones that are wrong in every context (هاذا، لاكن، اذا، إنشاء الله، الي، comma direction) and may be applied without asking; the rest are only suggestions the user picks from
object ArabicSpell {
    enum class Kind { WORD, HAMZA, TAA, REPEAT, PUNCT, SPACE, DICT }

    class Issue(val start: Int, val end: Int, val suggestions: List<String>, val sure: Boolean, val kind: Kind) {
        val best: String? get() = suggestions.firstOrNull()
    }

    private const val LETTERS = "ء-غف-يٱ-ۓ"
    private val WORD = Regex("[${LETTERS}ـً-ْٰ]+")
    private val HAS_ARABIC = Regex("[${LETTERS}]")
    private val DIACRITICS = Regex("[ً-ْٰ]")

    private val SURE = hashMapOf(
        "هاذا" to "هذا", "هاذه" to "هذه", "هاذي" to "هذي", "ذالك" to "ذلك", "هاكذا" to "هكذا", "هاؤلاء" to "هؤلاء", "هائولاء" to "هؤلاء",
        "لاكن" to "لكن", "لاكنه" to "لكنه", "لاكني" to "لكني", "لاكنها" to "لكنها", "لاكنك" to "لكنك", "لاكنهم" to "لكنهم",
        "اللذي" to "الذي", "اللتي" to "التي", "اللذين" to "الذين", "الذى" to "الذي", "التى" to "التي",
        "شيئ" to "شيء", "مسؤل" to "مسؤول", "مسؤلية" to "مسؤولية", "مسؤلين" to "مسؤولين",
        "الي" to "إلى", "الى" to "إلى", "حتي" to "حتى", "متي" to "متى", "علي" to "علي",
        "اذا" to "إذا", "انا" to "أنا", "اين" to "أين", "ايضا" to "أيضًا", "ايضاً" to "أيضًا", "أيضا" to "أيضًا",
        "امس" to "أمس", "اكثر" to "أكثر", "اقل" to "أقل", "اول" to "أول", "احسن" to "أحسن", "اسوأ" to "أسوأ",
        "انت" to "أنت", "انتم" to "أنتم", "انتما" to "أنتما", "انتن" to "أنتن", "انتي" to "أنتِ", "اسف" to "آسف", "اسفة" to "آسفة",
        "اذن" to "إذن", "او" to "أو", "ام" to "أم", "امام" to "أمام", "اخي" to "أخي", "اختي" to "أختي", "اخوك" to "أخوك",
        "لان" to "لأن", "لانه" to "لأنه", "لانها" to "لأنها", "لانك" to "لأنك", "لاني" to "لأني", "لانهم" to "لأنهم",
        "اريد" to "أريد", "اعرف" to "أعرف", "اعتقد" to "أعتقد", "اظن" to "أظن", "احب" to "أحب", "اكيد" to "أكيد", "متاكد" to "متأكد", "متاكدة" to "متأكدة", "سوال" to "سؤال", "اهلا" to "أهلًا", "اهلاً" to "أهلًا",
        "اسئلة" to "أسئلة", "اسئله" to "أسئلة", "اصدقاء" to "أصدقاء", "اطفال" to "أطفال", "ايام" to "أيام", "اشياء" to "أشياء",
        "إسم" to "اسم", "إبن" to "ابن", "إبنة" to "ابنة", "إثنين" to "اثنين", "إثنان" to "اثنان", "إمرأة" to "امرأة", "إمرأه" to "امرأة",
        "إنتهى" to "انتهى", "إنتظار" to "انتظار", "إنتظر" to "انتظر", "إختيار" to "اختيار", "إجتماع" to "اجتماع", "إتصال" to "اتصال",
        "إتفاق" to "اتفاق", "إشتراك" to "اشتراك", "إنتشار" to "انتشار", "إنتقال" to "انتقال", "إنطلاق" to "انطلاق", "إلتزام" to "التزام",
        "إبتسامة" to "ابتسامة", "إحتياج" to "احتياج", "إحترام" to "احترام", "إختبار" to "اختبار", "إنتخابات" to "انتخابات",
        "انشالله" to "إن شاء الله", "إنشالله" to "إن شاء الله", "انشاءالله" to "إن شاء الله", "ماشاءالله" to "ما شاء الله",
    ).also { it.remove("علي") }

    private val CHOICES = hashMapOf(
        "ان" to listOf("أن", "إن"), "الا" to listOf("إلا", "ألا"), "اخر" to listOf("آخر", "أخر"), "انه" to listOf("أنه", "إنه"),
        "انها" to listOf("أنها", "إنها"), "انك" to listOf("أنك", "إنك"), "اني" to listOf("أني", "إني"), "انهم" to listOf("أنهم", "إنهم"),
        "اما" to listOf("أما", "إما"), "علي" to listOf("على", "علي"), "الان" to listOf("الآن"), "اذ" to listOf("إذ"),
    )

    private val PHRASES = listOf(
        Regex("(?<![${LETTERS}])(?:ان|إن|أن)\\s*شاء\\s*الله(?![${LETTERS}])|(?<![${LETTERS}])[اإ]نشاء\\s*الله(?![${LETTERS}])") to "إن شاء الله",
        Regex("(?<![${LETTERS}])ما\\s*شاء\\s*الله(?![${LETTERS}])|(?<![${LETTERS}])ماشاء\\s+الله(?![${LETTERS}])") to "ما شاء الله",
    )

    private val TAA_EXCEPTIONS = hashSetOf(
        "الله", "اله", "الإله", "الآله", "الوجه", "الفقه", "التنبيه", "الشبه", "الاتجاه", "المياه", "الانتباه", "الأشباه", "المتشابه",
        "التشابه", "الاشتباه", "التوجه", "التفقه", "الرفاه", "الإكراه", "التمويه", "التشويه", "الترفيه", "المشتبه", "الشفاه", "الأفواه",
    )

    private val PREFIXES = listOf("و", "ف")

    fun hasArabic(text: CharSequence): Boolean = HAS_ARABIC.containsMatchIn(text)

    fun check(text: CharSequence, ignored: Set<String> = emptySet()): List<Issue> {
        val s = text.toString()
        if (!hasArabic(s)) return emptyList()
        val out = ArrayList<Issue>()
        val taken = BooleanArray(s.length + 1)
        fun add(issue: Issue) {
            if (issue.start < 0 || issue.end > s.length || issue.start >= issue.end) return
            for (i in issue.start until issue.end) if (taken[i]) return
            for (i in issue.start until issue.end) taken[i] = true
            out.add(issue)
        }

        for ((re, fix) in PHRASES) {
            for (m in re.findAll(s)) if (m.value != fix) add(Issue(m.range.first, m.range.last + 1, listOf(fix), true, Kind.WORD))
        }

        for (m in WORD.findAll(s)) {
            val raw = m.value
            val word = raw.replace(DIACRITICS, "").replace("ـ", "")
            if (word in ignored) continue
            val start = m.range.first
            val end = m.range.last + 1
            val found = lookup(word)
            if (found != null) {
                add(Issue(start, end, found.first, found.second, found.third))
                continue
            }
            if (raw.contains('ـ') && word.length >= 2) {
                add(Issue(start, end, listOf(raw.replace("ـ", "")), false, Kind.REPEAT))
                continue
            }
            val collapsed = word.replace(Regex("([${LETTERS}])\\1{2,}"), "$1")
            if (collapsed != word) {
                add(Issue(start, end, listOf(collapsed, word.replace(Regex("([${LETTERS}])\\1{2,}"), "$1$1")).distinct(), false, Kind.REPEAT))
                continue
            }
            if (word.startsWith("ال") && word.length >= 5 && word.endsWith("ه") && word !in TAA_EXCEPTIONS) {
                add(Issue(start, end, listOf(word.dropLast(1) + "ة"), false, Kind.TAA))
            }
        }

        val arabicBefore = Regex("(?<=[${LETTERS}ً-ْ])\\s*([,?;])")
        for (m in arabicBefore.findAll(s)) {
            val g = m.groups[1] ?: continue
            val fix = when (g.value) { "," -> "،"; "?" -> "؟"; else -> "؛" }
            add(Issue(g.range.first, g.range.last + 1, listOf(fix), true, Kind.PUNCT))
        }
        for (m in Regex("(?<=[${LETTERS}ً-ْ])[  ]+(?=[،؟؛!:])").findAll(s)) {
            add(Issue(m.range.first, m.range.last + 1, listOf(""), true, Kind.SPACE))
        }
        for (m in Regex("[،؛](?=[${LETTERS}])").findAll(s)) {
            add(Issue(m.range.first, m.range.last + 1, listOf(m.value + " "), true, Kind.SPACE))
        }
        for (m in Regex("(?<=\\S) {2,}(?=\\S)").findAll(s)) {
            add(Issue(m.range.first, m.range.last + 1, listOf(" "), true, Kind.SPACE))
        }
        for (m in Regex("(?<![${LETTERS}\\S])و[  ]+(?=[${LETTERS}])").findAll(s)) {
            add(Issue(m.range.first, m.range.last + 1, listOf("و"), true, Kind.SPACE))
        }
        out.sortBy { it.start }
        return out
    }

    private fun lookup(word: String): Triple<List<String>, Boolean, Kind>? {
        SURE[word]?.let { return Triple(listOf(it), true, if ("أإآ".contains(it.first()) || word.first() == 'إ') Kind.HAMZA else Kind.WORD) }
        CHOICES[word]?.let { return Triple(it, false, Kind.HAMZA) }
        if (word.startsWith("إست") && word.length >= 6) return Triple(listOf("است" + word.substring(3)), true, Kind.HAMZA)
        for (p in PREFIXES) {
            if (word.length <= p.length + 1 || !word.startsWith(p)) continue
            val rest = word.substring(p.length)
            SURE[rest]?.let { if (!it.contains(' ')) return Triple(listOf(p + it), true, Kind.HAMZA) }
            CHOICES[rest]?.let { list -> return Triple(list.map { p + it }, false, Kind.HAMZA) }
        }
        return null
    }

    // entiny: fixes are applied from the end so earlier offsets stay valid
    // entiny: one fix can expose the next (a comma turned arabic then loses the space before it), so a few passes run
    fun applySure(text: android.text.Editable, ignored: Set<String> = emptySet()): Int {
        var total = 0
        repeat(3) {
            val issues = check(text, ignored).filter { it.sure && it.best != null }
            if (issues.isEmpty()) return total
            for (issue in issues.asReversed()) text.replace(issue.start, issue.end, issue.best)
            total += issues.size
        }
        return total
    }

    fun fixAll(text: String, ignored: Set<String> = emptySet()): String {
        val sb = StringBuilder(text)
        repeat(3) {
            val issues = check(sb, ignored).filter { it.sure && it.best != null }
            if (issues.isEmpty()) return sb.toString()
            for (issue in issues.asReversed()) sb.replace(issue.start, issue.end, issue.best!!)
        }
        return sb.toString()
    }
}
