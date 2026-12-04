package desu.inugram.ui.disguise

import desu.inugram.InuConfig
import desu.inugram.helpers.InuPrefs
import desu.inugram.helpers.security.SecretHash

// entiny: a working calculator is the point -- a fake one is spotted in a second
object CalculatorGate {
    private val prefs by lazy {
        InuPrefs.of("inugram_calculator")
    }

    @JvmStatic
    fun isEnabled(): Boolean = InuConfig.CALCULATOR_DISGUISE.value && hasCode()

    fun hasCode(): Boolean = prefs.contains("gateHash") && prefs.contains("gateSalt")

    fun setCode(code: String) {
        SecretHash.store(prefs, "gateHash", "gateSalt", code.trim())
    }

    fun removeCode() {
        prefs.edit().remove("gateHash").remove("gateSalt").apply()
    }

    @JvmStatic
    fun matches(entry: String): Boolean =
        hasCode() && SecretHash.verify(prefs, "gateHash", "gateSalt", entry.trim())

    @JvmStatic
    fun evaluate(expression: String): String? = runCatching { Evaluator(expression).parse() }
        .getOrNull()
        ?.let { format(it) }

    private fun format(value: Double): String {
        if (!value.isFinite()) return "-"
        if (value == Math.floor(value) && Math.abs(value) < 1e15) return value.toLong().toString()
        return java.math.BigDecimal(value).setScale(8, java.math.RoundingMode.HALF_UP)
            .stripTrailingZeros().toPlainString()
    }

    // entiny: a tiny recursive-descent parser, so the disguise pulls in no scripting engine
    private class Evaluator(private val source: String) {
        private var index = 0

        fun parse(): Double {
            val value = expression()
            skipSpace()
            if (index < source.length) throw IllegalArgumentException("trailing input")
            return value
        }

        private fun skipSpace() {
            while (index < source.length && source[index] == ' ') index++
        }

        private fun eat(char: Char): Boolean {
            skipSpace()
            if (index < source.length && source[index] == char) {
                index++
                return true
            }
            return false
        }

        private fun expression(): Double {
            var value = term()
            while (true) {
                value = when {
                    eat('+') -> value + term()
                    eat('-') -> value - term()
                    else -> return value
                }
            }
        }

        private fun term(): Double {
            var value = factor()
            while (true) {
                value = when {
                    eat('*') -> value * factor()
                    eat('/') -> value / factor()
                    eat('%') -> value % factor()
                    else -> return value
                }
            }
        }

        private fun factor(): Double {
            if (eat('+')) return factor()
            if (eat('-')) return -factor()
            skipSpace()
            val start = index
            if (eat('(')) {
                val value = expression()
                if (!eat(')')) throw IllegalArgumentException("unbalanced")
                return value
            }
            while (index < source.length && (source[index].isDigit() || source[index] == '.')) index++
            if (start == index) throw IllegalArgumentException("number expected")
            return source.substring(start, index).toDouble()
        }
    }
}
