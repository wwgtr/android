package desu.inugram.helpers.chat

import org.telegram.tgnet.TLRPC

// entiny: thousands of combining marks or joiners stacked on one character make text layout hang the app; each stack is trimmed before any layout and the entities are shifted to match
object TextGuard {
    private const val MAX_MARKS = 6
    private const val MAX_JOINERS = 12
    private const val MAX_CONTROLS = 16

    private fun isMark(cp: Int): Boolean {
        val t = Character.getType(cp)
        return t == Character.NON_SPACING_MARK.toInt() || t == Character.ENCLOSING_MARK.toInt() || t == Character.COMBINING_SPACING_MARK.toInt()
    }

    private fun isJoiner(cp: Int): Boolean =
        cp == 0x200D || cp == 0x200C || cp in 0xFE00..0xFE0F || cp in 0xE0100..0xE01EF || cp in 0xE0020..0xE007F || cp == 0x034F

    private fun isControl(cp: Int): Boolean =
        cp in 0x202A..0x202E || cp in 0x2066..0x2069 || cp == 0x200E || cp == 0x200F || cp == 0x061C || cp == 0x200B || cp == 0x2060 || cp == 0xFEFF

    private fun needs(text: String): Boolean {
        var marks = 0
        var joiners = 0
        var controls = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            when {
                isMark(cp) -> { if (++marks > MAX_MARKS) return true }
                isJoiner(cp) -> { if (++joiners > MAX_JOINERS) return true }
                isControl(cp) -> { if (++controls > MAX_CONTROLS) return true }
                else -> { marks = 0; joiners = 0; controls = 0 }
            }
            i += Character.charCount(cp)
        }
        return false
    }

    @JvmStatic
    fun apply(message: TLRPC.Message?) {
        val text = message?.message ?: return
        if (text.length < 8 || !needs(text)) return
        val out = StringBuilder(text.length)
        val map = IntArray(text.length + 1)
        var marks = 0
        var joiners = 0
        var controls = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val n = Character.charCount(cp)
            val keep = when {
                isMark(cp) -> ++marks <= MAX_MARKS
                isJoiner(cp) -> ++joiners <= MAX_JOINERS
                isControl(cp) -> ++controls <= MAX_CONTROLS
                else -> { marks = 0; joiners = 0; controls = 0; true }
            }
            for (k in 0 until n) map[i + k] = out.length
            if (keep) out.appendCodePoint(cp)
            i += n
        }
        map[text.length] = out.length
        message.message = out.toString()
        val entities = message.entities ?: return
        val it = entities.iterator()
        while (it.hasNext()) {
            val e = it.next()
            val start = e.offset.coerceIn(0, text.length)
            val end = (e.offset + e.length).coerceIn(start, text.length)
            e.offset = map[start]
            e.length = map[end] - map[start]
            if (e.length <= 0) it.remove()
        }
    }
}
