package org.ecangi.agent.iaaa.metacog

/**
 * Checks the raw form before Android's lenient JSONObject can discard repeated keys or recurse deeply.
 * A form needs at most four containers: root, facts array, fact object, event/given object.
 */
internal object CausalFormSyntax {
    private const val MAX_DEPTH = 4
    private const val UNICODE_HEX_DIGITS = 4

    fun accepts(text: String): Boolean = try {
        Reader(text).read()
        true
    } catch (_: IllegalArgumentException) {
        false
    }

    private class Reader(private val text: String) {
        private var at = 0

        fun read() {
            objectValue(1)
            space()
            require(at == text.length)
        }

        private fun objectValue(depth: Int) {
            require(depth <= MAX_DEPTH)
            require(consume('{'))
            if (consume('}')) return
            val keys = mutableSetOf<String>()
            do {
                require(keys.add(string(key = true)))
                require(consume(':'))
                value(depth + 1)
            } while (consume(','))
            require(consume('}'))
        }

        private fun arrayValue(depth: Int) {
            require(depth <= MAX_DEPTH)
            require(consume('['))
            if (consume(']')) return
            do {
                value(depth + 1)
            } while (consume(','))
            require(consume(']'))
        }

        private fun value(depth: Int) {
            space()
            when (text.getOrNull(at)) {
                '{' -> objectValue(depth)
                '[' -> arrayValue(depth)
                '"' -> string(key = false)
                't' -> literal("true")
                'f' -> literal("false")
                'n' -> literal("null")
                else -> at += requireNotNull(NUMBER.matchAt(text, at)).value.length
            }
        }

        private fun string(key: Boolean): String {
            require(consume('"'))
            val start = at
            var c = next()
            while (c != '"') {
                require(c >= ' ')
                if (c == '\\') {
                    require(!key)
                    escape()
                }
                c = next()
            }
            return text.substring(start, at - 1)
        }

        private fun escape() {
            val c = next()
            if (c == 'u') {
                repeat(UNICODE_HEX_DIGITS) { require(next() in "0123456789abcdefABCDEF") }
            } else {
                require(c in "\"\\/bfnrt")
            }
        }

        private fun literal(token: String) {
            require(text.startsWith(token, at))
            at += token.length
        }

        private fun next(): Char {
            require(at < text.length)
            return text[at++]
        }

        private fun space() {
            while (at < text.length && text[at] in " \t\r\n") at++
        }

        private fun consume(c: Char): Boolean {
            space()
            val matches = text.getOrNull(at) == c
            if (matches) at++
            return matches
        }

    }

    private val NUMBER = Regex("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?")
}
