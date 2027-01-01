package org.ecangi.agent.iaaa

import org.json.JSONObject

/**
 * The same receipt grammar on Android and the JVM. org.json may accept comments, unquoted keys and last-wins
 * duplicates depending on the platform. Check standard JSON syntax and unique decoded member names before asking
 * the existing parser to materialize the object. This is validation, not a replacement JSON data model.
 */
internal object StrictJson {
    fun objectOrNull(raw: String): JSONObject? = runCatching {
        Grammar(raw).wholeObject()
        JSONObject(raw)
    }.getOrNull()

    private class Grammar(private val text: String) {
        private var i = 0

        private fun space() {
            while (i < text.length && text[i] in " \t\r\n") i++
        }

        private fun take(c: Char): Boolean {
            space()
            if (i >= text.length || text[i] != c) return false
            i++
            return true
        }

        private fun need(c: Char) { require(take(c)) { "Expected JSON delimiter" } }

        fun wholeObject() {
            obj(1)
            space()
            require(i == text.length) { "Trailing JSON input" }
        }

        private fun obj(depth: Int) {
            require(depth <= MAX_DEPTH) { "JSON nesting too deep" }
            need('{')
            if (take('}')) return
            val names = HashSet<String>()
            do {
                require(names.add(string())) { "Duplicate JSON member" }
                need(':')
                value(depth + 1)
            } while (take(','))
            need('}')
        }

        private fun array(depth: Int) {
            require(depth <= MAX_DEPTH) { "JSON nesting too deep" }
            need('[')
            if (take(']')) return
            do { value(depth + 1) } while (take(','))
            need(']')
        }

        private fun value(depth: Int) {
            require(depth <= MAX_DEPTH) { "JSON nesting too deep" }
            space()
            when (text.getOrNull(i)) {
                '{' -> obj(depth)
                '[' -> array(depth)
                '"' -> string()
                't' -> literal("true")
                'f' -> literal("false")
                'n' -> literal("null")
                else -> number()
            }
        }

        private fun literal(value: String) {
            require(text.startsWith(value, i)) { "Invalid JSON literal" }
            i += value.length
        }

        private fun string(): String {
            need('"')
            val result = StringBuilder()
            while (i < text.length) {
                val c = text[i++]
                if (c == '"') return result.toString()
                require(c >= ' ') { "Unescaped JSON control" }
                result.append(if (c == '\\') escape() else c)
            }
            error("Unterminated JSON string")
        }

        private fun escape(): Char {
            require(i < text.length) { "Unterminated JSON escape" }
            return when (val e = text[i++]) {
                '"', '\\', '/' -> e
                'b' -> '\b'
                'f' -> '\u000c'
                'n' -> '\n'
                'r' -> '\r'
                't' -> '\t'
                'u' -> unicode()
                else -> error("Invalid JSON escape")
            }
        }

        private fun unicode(): Char {
            require(i + HEX_WIDTH <= text.length) { "Short JSON escape" }
            val digits = text.substring(i, i + HEX_WIDTH)
            require(digits.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' })
            i += HEX_WIDTH
            return digits.toInt(HEX_RADIX).toChar()
        }

        private fun digit() = text.getOrNull(i) in '0'..'9'

        private fun number() {
            if (text.getOrNull(i) == '-') i++
            require(digit()) { "Invalid JSON number" }
            if (text[i] == '0') i++ else while (digit()) i++
            if (text.getOrNull(i) == '.') {
                i++
                require(digit()) { "Missing JSON fraction" }
                while (digit()) i++
            }
            if (text.getOrNull(i) == 'e' || text.getOrNull(i) == 'E') {
                i++
                if (text.getOrNull(i) == '+' || text.getOrNull(i) == '-') i++
                require(digit()) { "Missing JSON exponent" }
                while (digit()) i++
            }
        }
    }

    private const val MAX_DEPTH = 128
    private const val HEX_WIDTH = 4
    private const val HEX_RADIX = 16
}
