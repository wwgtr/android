package desu.inugram.helpers.chat

import java.util.regex.Pattern

// entiny: words compile to a regex that matches every arabic spelling in the original text, so clean keeps real offsets
object WordPattern {
    private const val MARKS = "\\u064B-\\u065F\\u0670\\u0640\\u06D6-\\u06ED\\u200B-\\u200F"
    private const val BETWEEN = "[$MARKS]*"

    private val VARIANTS: Map<Char, String> = mapOf(
        'ا' to "اأإآٱ",
        'ه' to "هة",
        'ي' to "يىئی",
        'و' to "وؤ",
        'ك' to "كک",
    )

    @JvmStatic
    fun normalize(text: CharSequence): String {
        val out = StringBuilder(text.length)
        for (raw in text) {
            if (isMark(raw)) continue
            val c = when (raw) {
                'أ', 'إ', 'آ', 'ٱ' -> 'ا'
                'ة' -> 'ه'
                'ى', 'ئ', 'ی' -> 'ي'
                'ؤ' -> 'و'
                'ک' -> 'ك'
                else -> raw
            }
            out.append(c.lowercaseChar())
        }
        return out.toString()
    }

    private fun isMark(c: Char): Boolean =
        c in 'ً'..'ٟ' || c == 'ٰ' || c == 'ـ' || c in 'ۖ'..'ۭ' || c in '​'..'‏'

    @JvmStatic
    fun splitWords(raw: String): List<String> =
        raw.split('\n', ',', '،', ';', '؛').map { normalize(it.trim()) }.filter { it.isNotEmpty() }.distinct()

    @JvmStatic
    fun toRegex(raw: String, wholeWord: Boolean): String? {
        val words = splitWords(raw)
        if (words.isEmpty()) return null
        val alternatives = words.sortedByDescending { it.length }.joinToString("|") { word ->
            buildString {
                word.forEachIndexed { index, c ->
                    if (index > 0) append(BETWEEN)
                    if (c == ' ') {
                        append("\\s+")
                    } else {
                        val variants = VARIANTS[c]
                        if (variants != null) append('[').append(variants).append(']') else append(Pattern.quote(c.toString()))
                    }
                }
            }
        }
        return if (wholeWord) "(?<![\\p{L}\\p{N}])(?:$alternatives)$BETWEEN(?![\\p{L}\\p{N}])" else "(?:$alternatives)"
    }

    @JvmStatic
    fun compile(raw: String, wholeWord: Boolean, caseInsensitive: Boolean): Pattern? {
        val regex = toRegex(raw, wholeWord) ?: return null
        val flags = if (caseInsensitive) Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE else 0
        return runCatching { Pattern.compile(regex, flags) }.getOrNull()
    }
}
