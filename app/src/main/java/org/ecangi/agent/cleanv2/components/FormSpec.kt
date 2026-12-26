package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.governance.PrivateValues
import org.json.JSONArray
import org.json.JSONObject

/**
 * A short form inside an answer: a fenced block named "form" holding {"title":…,"fields":[{"label":"…",
 * "type":"text"|"number"|"choice"|"yesno","options":[…]}]}. What he fills in goes to the message box, never anywhere
 * else: he reads it and sends it himself.
 */
internal data class FormSpec(val title: String, val fields: List<Field>) {
    enum class Kind { TEXT, NUMBER, CHOICE, YESNO }
    data class Field(val label: String, val kind: Kind, val options: List<String>)

    /** The message he will see in the box; an empty field is left out. */
    fun message(answers: List<String>): String = (listOf(title).filter { it.isNotBlank() } +
        fields.zip(answers).filter { it.second.isNotBlank() }.map { (field, said) -> field.label + ": " + said.trim() })
        .joinToString("\n")

    /** Whatever the form asked in whatever language: a card, a password or a key he typed does not go into the chat. */
    fun holdsSecret(answers: List<String>): Boolean = (answers + message(answers)).any { words ->
        PrivateValues.find(words).any { it.kind in SECRETS } }

    companion object {
        const val MAX_FIELDS = 12
        private const val MAX_OPTIONS = 10
        private const val MAX_LABEL = 100
        private const val MAX_OPTION = 60
        /** Eagle asks for no secret in a chat, neither in the title nor in a field or a choice; those are typed only in the settings, into the phone's own vault. */
        private val SECRETS = setOf(PrivateValues.Kind.SECRET, PrivateValues.Kind.KEY, PrivateValues.Kind.CARD)

        fun parse(text: String): FormSpec? = runCatching {
            val json = JSONObject(text.trim())
            val rows = json.getJSONArray("fields")
            val fields = (0 until rows.length()).map { field(rows.getJSONObject(it)) }
            val words = listOf(json.optString("title")) + fields.flatMap { listOf(it.label) + it.options }
            FormSpec(json.optString("title").take(ChartSpec.MAX_TITLE), fields).takeIf { fields.size in 1..MAX_FIELDS &&
                fields.all { it.label.isNotBlank() } && !PrivateValues.asksForSecret(words.joinToString("\n")) }
        }.getOrNull()

        private fun field(json: JSONObject): Field {
            val options = (json.optJSONArray("options") ?: JSONArray()).let { o ->
                (0 until o.length()).map { o.getString(it).trim().take(MAX_OPTION) } }
            val kind = Kind.valueOf(json.optString("type", "text").uppercase(java.util.Locale.ROOT))
            require(kind != Kind.CHOICE || options.size in 2..MAX_OPTIONS)
            return Field(json.getString("label").trim().take(MAX_LABEL), kind, options)
        }
    }
}
