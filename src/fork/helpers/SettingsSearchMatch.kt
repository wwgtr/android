package desu.inugram.helpers

// entiny: settings search that ignores arabic letter forms, the "ال" prefix and word position, keeping indexes aligned
object SettingsSearchMatch {
    private fun fold(c: Char): Char = when (c) {
        'أ', 'إ', 'آ', 'ٱ' -> 'ا'
        'ة' -> 'ه'
        'ى', 'ئ', 'ی' -> 'ي'
        'ؤ' -> 'و'
        'ک' -> 'ك'
        else -> c
    }

    private fun fold(s: String): String {
        val out = CharArray(s.length)
        for (i in s.indices) out[i] = fold(s[i])
        return String(out)
    }

    // entiny: spacedTitle is " " + lowercased title as stock builds it; returns the stock-style index or -1
    @JvmStatic
    fun indexOf(spacedTitle: String, query: String): Int {
        if (query.isEmpty()) return -1
        val stock = spacedTitle.indexOf(" $query")
        if (stock >= 0) return stock
        val t = fold(spacedTitle)
        val q = fold(query)
        t.indexOf(" $q").let { if (it >= 0) return it }
        t.indexOf(" ال$q").let { if (it >= 0) return it + 2 }
        t.indexOf(" وال$q").let { if (it >= 0) return it + 3 }
        if (q.length >= 3) {
            val i = t.indexOf(q)
            if (i > 0) return i - 1
        }
        return -1
    }
}
