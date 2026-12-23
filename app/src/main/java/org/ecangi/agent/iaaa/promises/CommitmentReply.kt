package org.ecangi.agent.iaaa.promises

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate
import java.time.format.DateTimeParseException

/** Reads a model reply as plain data. A wrong shape is an error; a wrong single value is simply absent. */
internal class CommitmentReply private constructor(private val row: JsonObject) {
    companion object {
        private val spaces = Regex("""[\p{Z}\s]+""")
        const val QUOTE_LIMIT = 200

        fun rows(output: String, field: String): List<CommitmentReply> {
            val body = output.trim().removePrefix("```json").removePrefix("```").removeSuffix("```")
            val root = try {
                Json.parseToJsonElement(body) as? JsonObject
            } catch (_: SerializationException) {
                null
            }
            val list = requireNotNull(root?.get(field) as? JsonArray) { "Invalid commitment reply" }
            return list.map { CommitmentReply(requireNotNull(it as? JsonObject) { "Invalid commitment row" }) }
        }

        fun plain(text: String): String = spaces.replace(text, " ").trim()

        /** The words the model points to, only when they really are in [source]. */
        fun verbatim(words: String, source: String): String = plain(words).takeIf {
            it.isNotEmpty() && it.length <= QUOTE_LIMIT && it in plain(source)
        }.orEmpty()
    }

    private fun string(value: JsonElement?): String =
        (value as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()

    fun text(key: String): String = string(row[key].takeIf { it != JsonNull }).trim()

    fun texts(key: String): Set<String> = (row[key] as? JsonArray)?.map(::string)?.filter(String::isNotBlank)
        .orEmpty().toSet()

    fun date(key: String): LocalDate? = try {
        text(key).takeIf(String::isNotEmpty)?.let(LocalDate::parse)
    } catch (_: DateTimeParseException) {
        null
    }

    fun <T : Enum<T>> choice(key: String, values: List<T>): T? = values.firstOrNull { it.name.equals(text(key), true) }
}
