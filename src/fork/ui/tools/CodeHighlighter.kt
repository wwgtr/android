package desu.inugram.ui.tools

import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import org.telegram.ui.ActionBar.Theme

// entiny: a small one-pass tokenizer for code blocks: comments, strings, numbers and keywords of the common languages; unknown languages only get comments, strings and numbers
object CodeHighlighter {
    private val KEYWORDS = setOf(
        "abstract", "and", "as", "async", "await", "break", "case", "catch", "class", "const", "continue", "data", "def", "default", "del",
        "do", "elif", "else", "enum", "except", "export", "extends", "false", "final", "finally", "fn", "for", "from", "fun", "func",
        "function", "go", "if", "impl", "implements", "import", "in", "interface", "is", "lambda", "let", "match", "mod", "mut", "new",
        "nil", "none", "None", "not", "null", "object", "or", "override", "package", "pass", "private", "protected", "pub", "public",
        "raise", "return", "self", "static", "struct", "super", "switch", "this", "throw", "throws", "trait", "true", "True", "False",
        "try", "type", "typeof", "use", "val", "var", "void", "when", "where", "while", "with", "yield", "int", "long", "float", "double",
        "boolean", "bool", "char", "string", "String", "select", "SELECT", "FROM", "WHERE", "INSERT", "UPDATE", "DELETE", "JOIN", "echo",
    )
    private val HASH_COMMENT = setOf("py", "python", "sh", "bash", "zsh", "shell", "yaml", "yml", "toml", "rb", "ruby", "r", "conf", "ini", "dockerfile", "makefile", "ps1", "powershell", "pl")
    private val NO_KEYWORDS = setOf("", "json", "csv", "tsv", "xml", "html", "htm", "text", "txt", "diff", "patch")

    fun highlight(code: String, lang: String): CharSequence {
        if (code.length > 120_000) return code
        val dark = Theme.isCurrentThemeDark()
        val cKeyword = if (dark) 0xFFC792EA.toInt() else 0xFF8E24AA.toInt()
        val cString = if (dark) 0xFFC3E88D.toInt() else 0xFF2E7D32.toInt()
        val cComment = if (dark) 0xFF7F8C98.toInt() else 0xFF8A8F98.toInt()
        val cNumber = if (dark) 0xFFF78C6C.toInt() else 0xFFD84315.toInt()
        val cDiffAdd = if (dark) 0xFF8BD17C.toInt() else 0xFF2E7D32.toInt()
        val cDiffDel = if (dark) 0xFFFF7A7A.toInt() else 0xFFC62828.toInt()
        val l = lang.lowercase()
        val sb = SpannableStringBuilder(code)
        fun span(color: Int, s: Int, e: Int) = sb.setSpan(ForegroundColorSpan(color), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (l == "log") {
            var start = 0
            for (line in code.split('\n')) {
                val end = start + line.length
                val up = line.uppercase()
                when {
                    "ERROR" in up || "FATAL" in up || "EXCEPTION" in up || Regex("\\bE/").containsMatchIn(line) -> span(cDiffDel, start, end)
                    "WARN" in up || Regex("\\bW/").containsMatchIn(line) -> span(cNumber, start, end)
                    "DEBUG" in up || "VERBOSE" in up || Regex("\\b[DV]/").containsMatchIn(line) -> span(cComment, start, end)
                    "INFO" in up || Regex("\\bI/").containsMatchIn(line) -> span(cString, start, end)
                }
                start = end + 1
            }
            return sb
        }
        if (l == "diff" || l == "patch") {
            var start = 0
            for (line in code.split('\n')) {
                val end = start + line.length
                when {
                    line.startsWith("+") && !line.startsWith("+++") -> span(cDiffAdd, start, end)
                    line.startsWith("-") && !line.startsWith("---") -> span(cDiffDel, start, end)
                    line.startsWith("@@") -> span(cKeyword, start, end)
                }
                start = end + 1
            }
            return sb
        }
        val hash = l in HASH_COMMENT
        val keywords = l !in NO_KEYWORDS
        var i = 0
        val n = code.length
        while (i < n) {
            val c = code[i]
            when {
                c == '/' && i + 1 < n && code[i + 1] == '/' && !hash -> {
                    val e = code.indexOf('\n', i).let { if (it < 0) n else it }
                    span(cComment, i, e); i = e
                }
                c == '/' && i + 1 < n && code[i + 1] == '*' -> {
                    val e = code.indexOf("*/", i + 2).let { if (it < 0) n else it + 2 }
                    span(cComment, i, e); i = e
                }
                c == '#' && hash -> {
                    val e = code.indexOf('\n', i).let { if (it < 0) n else it }
                    span(cComment, i, e); i = e
                }
                c == '-' && i + 1 < n && code[i + 1] == '-' && (l == "sql" || l == "lua") -> {
                    val e = code.indexOf('\n', i).let { if (it < 0) n else it }
                    span(cComment, i, e); i = e
                }
                c == '<' && code.startsWith("<!--", i) -> {
                    val e = code.indexOf("-->", i + 4).let { if (it < 0) n else it + 3 }
                    span(cComment, i, e); i = e
                }
                c == '"' || c == '\'' || c == '`' -> {
                    var e = i + 1
                    while (e < n && code[e] != c && code[e] != '\n') { if (code[e] == '\\') e++; e++ }
                    e = (e + 1).coerceAtMost(n)
                    span(cString, i, e); i = e
                }
                c.isDigit() && (i == 0 || !code[i - 1].isLetterOrDigit() && code[i - 1] != '_') -> {
                    var e = i
                    while (e < n && (code[e].isLetterOrDigit() || code[e] == '.' || code[e] == '_')) e++
                    span(cNumber, i, e); i = e
                }
                keywords && (c.isLetter() || c == '_') -> {
                    var e = i
                    while (e < n && (code[e].isLetterOrDigit() || code[e] == '_')) e++
                    if (code.substring(i, e) in KEYWORDS) span(cKeyword, i, e)
                    i = e
                }
                else -> i++
            }
        }
        return sb
    }
}
