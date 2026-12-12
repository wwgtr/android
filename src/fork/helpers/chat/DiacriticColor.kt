package desu.inugram.helpers.chat

import android.text.Spannable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import desu.inugram.InuConfig

// entiny: tints only the arabic diacritic marks (tashkeel) in a different color from the letters; each mark is its own code point, so coloring it moves nothing and cannot overlap the text
object DiacriticColor {
    private const val DEFAULT_COLOR = 0xFFE53935.toInt()

    // combining arabic marks: signs, harakat/tanwin/shadda/sukun, superscript alef, quranic annotation, extended marks
    private fun isMark(cp: Int): Boolean =
        cp in 0x0610..0x061A ||
            cp in 0x064B..0x065F ||
            cp == 0x0670 ||
            cp in 0x06D6..0x06DC ||
            cp in 0x06DF..0x06E4 ||
            cp in 0x06E7..0x06E8 ||
            cp in 0x06EA..0x06ED ||
            cp in 0x08D3..0x08FF ||
            cp in 0x0859..0x085B

    @JvmStatic
    fun color(): Int = InuConfig.HARAKAT_COLOR.value.takeIf { it != 0 } ?: DEFAULT_COLOR

    @JvmStatic
    fun colorize(text: CharSequence?): CharSequence? {
        if (text.isNullOrEmpty() || !InuConfig.HARAKAT_COLORS.getValue()) return text
        var found = false
        for (c in text) if (isMark(c.code)) { found = true; break }
        if (!found) return text
        val sp: Spannable = if (text is Spannable) text else SpannableString.valueOf(text)
        val color = color()
        var i = 0
        val n = sp.length
        while (i < n) {
            if (isMark(sp[i].code)) {
                var j = i + 1
                while (j < n && isMark(sp[j].code)) j++
                // entiny: skip if this exact mark run is already tinted, so a re-generated layout doesn't stack spans
                val existing = sp.getSpans(i, j, ForegroundColorSpan::class.java)
                if (existing.isEmpty()) sp.setSpan(ForegroundColorSpan(color), i, j, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                i = j
            } else {
                i++
            }
        }
        return sp
    }
}
