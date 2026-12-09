package org.ecangi.agent.iaaa.documents

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.nio.ByteBuffer

/** Read the authored values, then compare with the request, never a second generator output. */
internal object DocumentContentVerifier {
    fun utf8(bytes: ByteArray): String = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()

    fun csv(request: DocumentRequest, bytes: ByteArray): Int {
        val actual = csvCells(utf8(bytes))
        val expected = requireNotNull(request.table).allRows.map { row -> row.map(::expectedCsvValue) }
        require(actual == expected) { "محتوى CSV لا يطابق الطلب" }
        return actual.size
    }

    // CSV strings that could execute as spreadsheet formulas must remain literal.
    private fun expectedCsvValue(value: Any): String {
        val text = value.toString()
        if (value !is String) return text
        val trimmed = value.trim()
        return if (trimmed.firstOrNull() in listOf('=', '+', '-', '@') &&
            trimmed.toBigDecimalOrNull() == null) "'$text" else text
    }

    internal fun csvCells(text: String): List<List<String>> {
        if (text.isEmpty()) return emptyList()
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var state = 0 // 0: unquoted, 1: quoted, 2: closed quote
        var endedRow = false
        var i = 0
        fun finishCell() { row.add(cell.toString()); cell.setLength(0); state = 0 }
        fun finishRow() { finishCell(); rows.add(row); row = ArrayList(); endedRow = true }
        while (i < text.length) {
            val ch = text[i++]
            endedRow = false
            if (state == 1) {
                if (ch == '"' && text.getOrNull(i) == '"') { cell.append('"'); i++ }
                else if (ch == '"') state = 2
                else cell.append(ch)
                continue
            }
            when (ch) {
                ',' -> finishCell()
                '\r', '\n' -> {
                    if (ch == '\r' && text.getOrNull(i) == '\n') i++
                    finishRow()
                }
                '"' -> {
                    require(state == 0 && cell.isEmpty()) { "خلية CSV غير صالحة" }
                    state = 1
                }
                else -> {
                    require(state == 0) { "خلية CSV غير صالحة" }
                    cell.append(ch)
                }
            }
        }
        require(state != 1) { "خلية CSV غير مكتملة" }
        if (!endedRow) finishRow()
        return rows
    }

    fun json(request: DocumentRequest, bytes: ByteArray) {
        JsonComparison(utf8(bytes)).verify(mapOf("title" to request.title, "content" to request.content))
    }

    /** Strict expected-driven reader; JSONTokener decodes only validated string tokens. */
    private class JsonComparison(private val input: String) {
        private var at = 0
        private val number = Regex("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?")
        private fun fail(): Nothing = throw IllegalArgumentException("محتوى JSON لا يطابق الطلب")
        private fun space() { while (at < input.length && input[at] in " \t\r\n") at++ }
        private fun take(ch: Char): Boolean {
            space()
            if (input.getOrNull(at) != ch) return false
            at++
            return true
        }
        private fun expect(ch: Char) { if (!take(ch)) fail() }
        private fun literal(token: String) {
            space()
            if (!input.startsWith(token, at)) fail()
            at += token.length
        }
        private fun string(): String {
            space()
            val start = at
            if (input.getOrNull(at++) != '"') fail()
            while (at < input.length) {
                when (val ch = input[at++]) {
                    '"' -> return JSONTokener(input.substring(start, at)).nextValue() as? String ?: fail()
                    '\\' -> when (input.getOrNull(at++)) {
                        '"', '\\', '/', 'b', 'f', 'n', 'r', 't' -> Unit
                        'u' -> repeat(4) {
                            if (input.getOrNull(at++) !in "0123456789abcdefABCDEF".toList()) fail()
                        }
                        else -> fail()
                    }
                    else -> if (ch.code < 32) fail()
                }
            }
            fail()
        }
        private fun numeric(expected: Number) {
            space()
            val start = at
            while (at < input.length && input[at] !in ",]} \t\r\n") at++
            val token = input.substring(start, at)
            if (!number.matches(token)) fail()
            val actual = token.toBigDecimalOrNull() ?: fail()
            val value = expected.toString().toBigDecimalOrNull() ?: fail()
            if (actual.compareTo(value) != 0) fail()
        }
        private fun objectValue(expected: Map<String, Any?>, depth: Int) {
            expect('{')
            val remaining = expected.keys.toMutableSet()
            if (!take('}')) {
                do {
                    val key = string()
                    if (!remaining.remove(key)) fail()
                    expect(':')
                    value(expected[key], depth + 1)
                } while (take(','))
                expect('}')
            }
            if (remaining.isNotEmpty()) fail()
        }
        private fun arrayValue(expected: JSONArray, depth: Int) {
            expect('[')
            for (i in 0 until expected.length()) {
                if (i > 0) expect(',')
                value(expected.get(i), depth + 1)
            }
            expect(']')
        }
        private fun value(expected: Any?, depth: Int) {
            require(depth <= 128) { "محتوى JSON متداخل بعمق غير مدعوم" }
            when {
                expected == null || expected === JSONObject.NULL -> literal("null")
                expected is JSONObject -> objectValue(expected.keys().asSequence().associateWith { expected.get(it) }, depth)
                expected is JSONArray -> arrayValue(expected, depth)
                expected is String -> if (string() != expected) fail()
                expected is Boolean -> literal(expected.toString())
                expected is Number -> numeric(expected)
                else -> fail()
            }
        }
        fun verify(expected: Map<String, Any?>) {
            objectValue(expected, 0)
            space()
            if (at != input.length) fail()
        }
    }
}
