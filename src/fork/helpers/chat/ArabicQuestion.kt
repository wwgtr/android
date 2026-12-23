package desu.inugram.helpers.chat

// entiny: adds the arabic question mark to lines that open with a question word; words that are often not a question (من، لو، ممكن) are left out on purpose
object ArabicQuestion {
    private val OPENERS = Regex(
        "^[وف]?(هل|ماذا|لماذا|كيف|أين|اين|متى|متي|أليس|اليس|شنو|اشنو|شكو|وين|ليش|شوكت|منو|شكد|اشكد|كم|شلون|اشلون|شخبار|شبي|شديسوي|شتسوي)(ك|كم|كن|ج|چ|ه|ها|هم|ي|نا)?$",
    )
    private val SKIPPED = setOf("هلو", "هلا", "مرحبا", "مرحباً", "مرحبًا", "السلام", "عليكم", "حبيبي", "حبيبتي", "عزيزي", "عزيزتي", "اخي", "أخي", "طيب", "زين", "يا")
    private val WORD = Regex("[ء-يٱ-ۓً-ْٰ]+")
    private val SENTENCE_END = charArrayOf('.', '!', '?', '؟', '…', '،', ',')

    /** where a question mark belongs, last line first so earlier offsets stay valid */
    fun positions(text: CharSequence): List<Int> {
        val s = text.toString()
        if (s.startsWith("/") || "://" in s) return emptyList()
        val out = ArrayList<Int>()
        var lineStart = 0
        for (line in s.split('\n')) {
            position(line)?.let { out.add(lineStart + it) }
            lineStart += line.length + 1
        }
        return out.asReversed()
    }

    private fun position(line: String): Int? {
        var last = line.length - 1
        // entiny: emojis and spaces may trail the sentence, the mark goes before them
        while (last >= 0 && !line[last].isLetterOrDigit() && line[last] !in SENTENCE_END && line[last] !in '\u064B'..'\u0652') last--
        if (last < 0 || line[last] in SENTENCE_END) return null
        val from = line.lastIndexOfAny(SENTENCE_END, last) + 1
        val first = WORD.findAll(line.substring(from, last + 1)).map { it.value }.firstOrNull { it !in SKIPPED } ?: return null
        return if (OPENERS.matches(first)) last + 1 else null
    }

    fun apply(text: android.text.Editable) {
        for (at in positions(text)) text.insert(at, "؟")
    }
}
