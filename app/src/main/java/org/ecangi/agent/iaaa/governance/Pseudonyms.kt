package org.ecangi.agent.iaaa.governance

import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.deepmemory.SecretFilter
import org.json.JSONArray
import org.json.JSONObject
import java.util.EnumMap

/**
 * PRC-06: before a request leaves for a model, each private value in it is replaced by a name of its own
 * ("PRIVATE-CARD-1"). The list of names stays in this object, on the phone; when the reply comes back the values are
 * put back in place, so he and the tools on his phone see the real ones. This hides values, it does not make him
 * anonymous: what is left in the text can still point to him.
 */
internal class Pseudonyms private constructor(
    /** What may leave. */
    val messages: JSONArray,
    private val values: Map<String, Value>,
    val counts: Map<PrivateValues.Kind, Int>
) {
    /** [bare]: it was a number of its own in structured data, so it goes back without quotes. */
    private class Value(val text: String, val kind: PrivateValues.Kind, val bare: Boolean)

    /** The reply with the real values in their places; [ownerWords] is what he himself wrote in this request. */
    fun back(turn: ModelTurn, ownerWords: String = ""): ModelTurn = if (values.isEmpty()) turn else turn.copy(
        content = turn.content?.let(::back), reasoningContent = turn.reasoningContent?.let(::back),
        toolCalls = turn.toolCalls.map { it.copy(arguments = arguments(it, ownerWords)) })

    fun back(text: String): String = put(text, json = JSON.containsMatchIn(text)) { true }

    /** For a reply still being written: a name of which only a part has arrived waits for the rest. */
    fun written(text: String): String = if (values.isEmpty()) text else back(text.dropLast(open(text)))

    /**
     * Tools on the phone get the real values. A tool whose words go to a public service gets only an address or a phone
     * number that he wrote himself in this request, or a link exactly as he wrote it: a page or a model that asks for
     * his card by its name gets the name.
     */
    private fun arguments(call: NativeToolCall, ownerWords: String): String {
        if (call.name !in OUTWARD) return put(call.arguments, json = true) { true }
        val whole = put(call.arguments, json = true) { true }
        val link = runCatching { JSONObject(whole).optString("url") }.getOrDefault("")
        return if (link.isNotBlank() && link in ownerWords) whole
            else put(call.arguments, json = true) { it.kind in REACHABLE && it.text in ownerWords }
    }

    private fun put(text: String, json: Boolean, allowed: (Value) -> Boolean): String {
        if (values.isEmpty()) return text
        val numbered = if (!json) text else QUOTED.replace(text) { found ->
            values[key(found)]?.takeIf { it.bare && allowed(it) }?.text ?: found.value }
        return TOKEN.replace(numbered) { found ->
            val value = values[key(found)]?.takeIf(allowed) ?: return@replace found.value
            if (json) JSONObject.quote(value.text).drop(1).dropLast(1) else value.text
        }
    }

    private fun open(text: String): Int {
        val tail = text.takeLast(LONGEST)
        ENDING.find(tail)?.let { return it.value.length }
        return (minOf(PREFIX.length, tail.length) downTo 1)
            .firstOrNull { PREFIX.startsWith(tail.takeLast(it), ignoreCase = true) } ?: 0
    }

    companion object {
        private const val PREFIX = "PRIVATE-"
        private const val LONGEST = 160
        private const val PASSES = 3
        private const val NAME = "PRIVATE-(CARD|IBAN|ACCOUNT|KEY|SECRET|PHONE|EMAIL)-([0-9]{1,9})(?![0-9])"
        private val TOKEN = Regex("(?i)$NAME(?:@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)*)?")
        private val QUOTED = Regex("(?i)\"$NAME\"")
        private val ENDING = Regex("(?i)PRIVATE-[A-Z]*(?:-[0-9]*(?:@[A-Za-z0-9.-]*)?)?$")
        private val JSON = Regex("^\\s*(?:```(?:json)?\\s*)?(?:\\{\\s*\"|\\[\\s*[\\[{\"])", RegexOption.IGNORE_CASE)
        /** What he may ask a public service about. */
        val REACHABLE = setOf(PrivateValues.Kind.PHONE, PrivateValues.Kind.EMAIL)
        /** Counted by separators only, so the same card written in two ways has one name. */
        private val SPACED = setOf(PrivateValues.Kind.CARD, PrivateValues.Kind.IBAN, PrivateValues.Kind.ACCOUNT,
            PrivateValues.Kind.PHONE)

        val OUTWARD = setOf("web_search", "read_web_page", "mcp_discover", "tool_find", "council_ask",
            "creative_insight", "youtube_video", "check_link")

        const val NOTE = "Values such as PRIVATE-CARD-1 or private-email-1@example.com are the owner's private " +
            "data, kept on " +
            "his phone. Write such a name exactly as it is wherever the value belongs: Eagle puts the real value there. " +
            "Never say that a value is missing or hidden, and never ask him for it."

        fun hasToken(text: String): Boolean = TOKEN.containsMatchIn(text)

        /** A name that is not given back says nothing to a public service. */
        fun without(text: String, instead: String): String = TOKEN.replace(text, instead)

        private fun key(found: MatchResult) = found.groupValues[1].uppercase() + "-" + found.groupValues[2].toInt()

        /**
         * Copies [all]; the caller's messages are not changed. The same value has the same name in the whole request.
         */
        fun hide(all: JSONArray): Pseudonyms {
            val names = Names(all.toString())
            val safe = JSONArray()
            for (i in 0 until all.length()) {
                val message = JSONObject(all.getJSONObject(i).toString())
                for (field in listOf("content", "reasoning_content")) when (val value = message.opt(field)) {
                    is String -> message.put(field, names.hide(value))
                    is JSONArray -> parts(value, names)
                }
                message.optJSONArray("tool_calls")?.let { calls(it, names) }
                safe.put(message)
            }
            return Pseudonyms(if (names.values.isEmpty()) safe else noted(safe), names.values, names.counts)
        }

        private fun parts(parts: JSONArray, names: Names) {
            for (i in 0 until parts.length()) parts.optJSONObject(i)?.let { part ->
                (part.opt("text") as? String)?.let { part.put("text", names.hide(it)) } }
        }

        private fun calls(calls: JSONArray, names: Names) {
            for (i in 0 until calls.length()) calls.optJSONObject(i)?.optJSONObject("function")?.let { call ->
                (call.opt("arguments") as? String)?.let { call.put("arguments", names.hide(it)) } }
        }

        /** Told once, behind the fixed rules, and only when something is hidden. */
        private fun noted(messages: JSONArray): JSONArray {
            val all = (0 until messages.length()).map { messages.getJSONObject(it) }
            val rules = all.takeWhile { it.optString("role") == "system" }
            val note = JSONObject().put("role", "system").put("content", NOTE)
            return JSONArray().apply { (rules + note + all.drop(rules.size)).forEach { put(it) } }
        }
    }

    /** Gives the names out. A name that is already written in the text belongs to nobody and is not used again. */
    private class Names(before: String) {
        val values = LinkedHashMap<String, Value>()
        val counts = EnumMap<PrivateValues.Kind, Int>(PrivateValues.Kind::class.java)
        private val given = HashMap<String, String>()
        private val taken = TOKEN.findAll(before).map(::key).toSet()

        /** Repeated until nothing is left, because a value can stand behind another one. */
        fun hide(text: String): String {
            var now = text
            repeat(PASSES) {
                val found = PrivateValues.find(now)
                if (found.isEmpty()) return now
                now = replaced(now, found)
            }
            return now
        }

        private fun replaced(text: String, found: List<PrivateValues.Found>): String {
            val out = StringBuilder()
            var at = 0
            found.forEach { one ->
                out.append(text, at, one.range.first)
                    .append(name(text.substring(one.range), one.kind, bare(text, one.range)))
                at = one.range.last + 1
            }
            return out.append(text, at, text.length).toString()
        }

        private fun bare(text: String, range: IntRange): Boolean = JSON.containsMatchIn(text) &&
            text.substring(0, range.first).trimEnd().lastOrNull().let { it == ':' || it == '[' || it == ',' } &&
            text.substring(range.last + 1).trimStart().firstOrNull().let { it == ',' || it == '}' || it == ']' } &&
            text.substring(range).all { it in '0'..'9' }

        private fun name(value: String, kind: PrivateValues.Kind, bare: Boolean): String {
            val same = if (kind in SPACED) SecretFilter.asciiDigits(value).filter(Char::isLetterOrDigit) else value
            return given.getOrPut("$kind $bare $same") {
                var number = values.keys.count { it.startsWith("$kind-") } + 1
                while ("$kind-$number" in taken || "$kind-$number" in values) number++
                values["$kind-$number"] = Value(value, kind, bare)
                counts.merge(kind, 1, Int::plus)
                // An address keeps its service, so "the message from my bank" can still be understood.
                if (kind == PrivateValues.Kind.EMAIL) "private-email-$number@" + value.substringAfterLast('@')
                    else "$PREFIX$kind-$number"
            }
        }
    }
}
