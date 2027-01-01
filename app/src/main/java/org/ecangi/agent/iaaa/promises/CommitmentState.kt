package org.ecangi.agent.iaaa.promises

import org.json.JSONArray
import org.json.JSONObject

enum class SourceOutcome { NEVER, OK, PARTIAL, UNAVAILABLE, FAILED, NO_BUDGET, OFF }

/** The last honest answer about one source. An unavailable source is never shown as an empty one. */
internal data class SourceReport(val outcome: SourceOutcome, val at: Long, val found: Int = 0)

/** What the engine remembers between runs: the owner's choices, how far it searched and what it already said. */
internal data class CommitmentState(
    val settings: CommitmentSettings = CommitmentSettings(),
    val mail: Map<String, MailProgress> = emptyMap(),
    val threads: Map<String, String> = emptyMap(),
    val files: Map<String, String> = emptyMap(),
    val chatsTo: Long = 0,
    val lastSearch: Long = 0,
    val lastAlert: Long = 0,
    val briefedOn: String = "",
    val conflicts: Set<String> = emptySet(),
    val reports: Map<CommitmentSource, SourceReport> = emptyMap(),
    val chatsFrom: Long = 0,
    /** Readings the model answered wrongly, by conversation: how often, so one can never block the others. */
    val tries: Map<String, String> = emptyMap(),
    val health: CommitmentHealth = CommitmentHealth(),
    /** Notes after [chatsTo] that were read so far, by note: how many of their passages. */
    val chatsRead: Map<String, String> = emptyMap(),
    /** Notes after this moment still wait to be compared with what his mail, files and WhatsApp hold; 0: none. */
    val chatsOwed: Long = 0,
    /** Notes up to this moment were searched for commitments; read again, they are only compared. */
    val chatsKnown: Long = 0
) {
    data class MailProgress(
        val searchedTo: Long, val waiting: List<MailWindow>,
        /** The oldest moment that is searched or waiting. */
        val from: Long = 0
    )

    fun report(source: CommitmentSource, outcome: SourceOutcome, at: Long, found: Int = 0): CommitmentState =
        copy(reports = reports + (source to SourceReport(outcome, at, found)))

    companion object {
        private const val MAX_THREADS = 800
        private const val MAX_FILES = 3000
        private const val MAX_CONFLICTS = 200
        private const val MAX_TRIES = 200
        private const val TO = "to"
        private const val FROM = "from"

        fun encode(state: CommitmentState): JSONObject = JSONObject()
            .put("settings", CommitmentSettings.encode(state.settings))
            .put("mail", JSONObject().apply { state.mail.forEach { (id, done) -> put(id, progress(done)) } })
            .put("threads", texts(state.threads, MAX_THREADS)).put("files", texts(state.files, MAX_FILES))
            .put("chatsTo", state.chatsTo).put("lastSearch", state.lastSearch).put("lastAlert", state.lastAlert)
            .put("briefedOn", state.briefedOn)
            .put("conflicts", JSONArray().apply {
                state.conflicts.toList().takeLast(MAX_CONFLICTS).forEach { put(it) }
            })
            .put("reports", JSONObject().apply {
                state.reports.forEach { (source, last) ->
                    put(source.name, JSONObject().put("outcome", last.outcome.name).put("at", last.at)
                        .put("found", last.found))
                }
            })
            .put("chatsFrom", state.chatsFrom).put("tries", texts(state.tries, MAX_TRIES))
            .put("health", CommitmentHealth.encode(state.health))
            .put("chatsRead", texts(state.chatsRead, MAX_THREADS))
            .put("chatsOwed", state.chatsOwed).put("chatsKnown", state.chatsKnown)

        private fun progress(done: MailProgress) = JSONObject().put(TO, done.searchedTo)
            .put("waiting", JSONArray().apply {
                done.waiting.forEach { put(JSONObject().put(FROM, it.from).put(TO, it.to).put("tries", it.tries)) }
            }).put(FROM, done.from)

        private fun texts(values: Map<String, String>, most: Int) = JSONArray().apply {
            values.entries.toList().takeLast(most).forEach { put(JSONArray().put(it.key).put(it.value)) }
        }

        fun decode(root: JSONObject): CommitmentState {
            val mail = root.getJSONObject("mail")
            val reports = root.getJSONObject("reports")
            val conflicts = root.getJSONArray("conflicts")
            return CommitmentState(CommitmentSettings.decode(root.getJSONObject("settings")),
                mail.keys().asSequence().associateWith { readProgress(mail.getJSONObject(it)) },
                pairs(root.getJSONArray("threads")), pairs(root.getJSONArray("files")),
                root.getLong("chatsTo"), root.getLong("lastSearch"), root.getLong("lastAlert"),
                root.getString("briefedOn"), List(conflicts.length()) { conflicts.getString(it) }.toSet(),
                reports.keys().asSequence().associate { name ->
                    val last = reports.getJSONObject(name)
                    CommitmentSource.valueOf(name) to SourceReport(SourceOutcome.valueOf(last.getString("outcome")),
                        last.getLong("at"), last.getInt("found"))
                }, root.getLong("chatsFrom"), pairs(root.getJSONArray("tries")),
                CommitmentHealth.decode(root.getJSONObject("health")),
                pairs(root.optJSONArray("chatsRead") ?: JSONArray()),
                root.optLong("chatsOwed"), root.optLong("chatsKnown"))
        }

        private fun readProgress(row: JSONObject): MailProgress {
            val waiting = row.getJSONArray("waiting")
            return MailProgress(row.getLong(TO), List(waiting.length()) { index ->
                waiting.getJSONObject(index).let { MailWindow(it.getLong(FROM), it.getLong(TO), it.getInt("tries")) }
            }, row.getLong(FROM))
        }

        private fun pairs(list: JSONArray): Map<String, String> =
            (0 until list.length()).map(list::getJSONArray).associate { it.getString(0) to it.getString(1) }
    }
}
