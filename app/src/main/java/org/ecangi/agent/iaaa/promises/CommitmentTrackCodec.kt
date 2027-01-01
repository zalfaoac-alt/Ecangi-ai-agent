package org.ecangi.agent.iaaa.promises

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime

/** The track as it is written inside its promise row. Anything malformed is refused, never guessed. */
internal object CommitmentTrackCodec {
    const val FIELD = "track"
    private const val MAX_TEXT = 600
    private const val MAX_LINKS = 40
    private const val MAX_ALERTS = 200
    private const val STAGE = "stage"
    private const val VERSION = "version"
    private const val CHANNEL = "channel"
    private const val PROOF = "proof"
    private const val DUE = "due"

    fun encode(track: CommitmentTrack): JSONObject = JSONObject().put(VERSION, track.version)
        .put(STAGE, track.stage.name).put("grounding", track.grounding.name)
        .put("importance", track.importance.name).put("origin", origin(track.origin))
        .put("timing", timing(track.timing)).put("condition", track.condition)
        .put("needs", JSONArray().apply { track.needs.sorted().forEach { put(it) } })
        .put("history", JSONArray().apply { track.history.forEach { put(change(it)) } })
        .put("suggestion", track.suggestion?.let { offered ->
            JSONObject().put(STAGE, offered.stage.name).put(PROOF, proof(offered.proof))
                .put(DUE, offered.due?.toString())
        })
        .put("snoozedUntil", track.snoozedUntil).put("postponed", track.postponed)
        .put("alerts", JSONObject().apply { track.alerts.toSortedMap().forEach { (key, at) -> put(key, at) } })
        .put("draft", track.draft).put("detailed", track.detailed)
        .put("found", track.found?.let { JSONObject().put("kind", it.kind.name).put(DUE, it.due?.toString()) })
        .put("refused", JSONArray().apply { track.refused.sorted().forEach { put(it) } })

    private fun origin(value: CommitmentOrigin) = JSONObject().put(CHANNEL, value.channel.name)
        .put("label", value.label).put("uri", value.uri).put("sentAt", value.sentAt)

    private fun timing(value: CommitmentTiming) = JSONObject().put("words", value.words)
        .put("time", value.time?.toString()).put("from", value.from?.toString()).put("repeat", value.repeat.name)
        .put("verified", value.verified).put("day", value.day)

    private fun proof(value: CommitmentProof) = JSONObject().put(CHANNEL, value.channel.name)
        .put("thread", value.threadId).put("message", value.messageId).put("quote", value.quote).put("at", value.at)

    private fun change(value: CommitmentChange) = JSONObject().put(VERSION, value.version).put("at", value.at)
        .put(STAGE, value.stage.name).put("by", value.by.name).put(PROOF, value.proof?.let(::proof))
        .put(DUE, value.due?.toString())

    fun decode(row: JSONObject): CommitmentTrack {
        val times = row.getJSONObject("timing")
        val from = row.getJSONObject("origin")
        val alerts = row.getJSONObject("alerts")
        val offered = row.optJSONObject("suggestion")
        val track = CommitmentTrack(
            version = row.getInt(VERSION), stage = value(row, STAGE), grounding = value(row, "grounding"),
            importance = value(row, "importance"),
            origin = CommitmentOrigin(value(from, CHANNEL), from.getString("label"), from.getString("uri"),
                from.getLong("sentAt")),
            timing = CommitmentTiming(times.getString("words"), text(times, "time")?.let(LocalTime::parse),
                date(times, "from"), value(times, "repeat"), times.getBoolean("verified"),
                times.optInt("day")),
            condition = row.getString("condition"),
            needs = rows(row.getJSONArray("needs")) { list, at -> list.getString(at) }.toSet(),
            history = rows(row.getJSONArray("history")) { list, at -> readChange(list.getJSONObject(at)) },
            suggestion = offered?.let {
                CommitmentSuggestion(value(it, STAGE), readProof(it.getJSONObject(PROOF)), date(it, DUE))
            },
            snoozedUntil = row.getLong("snoozedUntil"), postponed = row.getInt("postponed"),
            alerts = alerts.keys().asSequence().associateWith { alerts.getLong(it) },
            draft = row.getString("draft"), detailed = row.getBoolean("detailed"),
            found = row.optJSONObject("found")?.let { CommitmentFound(value(it, "kind"), date(it, DUE)) },
            refused = rows(row.optJSONArray("refused") ?: JSONArray()) { list, at -> list.getString(at) }.toSet())
        require(valid(track)) { "Invalid commitment track" }
        return track
    }

    /** Free text of the track that must pass the same private-data check as the promise itself. */
    fun texts(track: CommitmentTrack): List<String> = listOf(track.origin.label, track.timing.words, track.condition,
        track.draft) + track.history.mapNotNull { it.proof?.quote } + listOfNotNull(track.suggestion?.proof?.quote)

    fun valid(track: CommitmentTrack): Boolean = track.version >= 1 && track.postponed >= 0 &&
        track.needs.size <= MAX_LINKS && track.alerts.size <= MAX_ALERTS && track.refused.size <= MAX_ALERTS &&
        track.history.size <= CommitmentLifecycle.MAX_HISTORY && texts(track).all { it.length <= MAX_TEXT }

    private fun readChange(row: JSONObject) = CommitmentChange(row.getInt(VERSION), row.getLong("at"),
        value(row, STAGE), value(row, "by"), row.optJSONObject(PROOF)?.let(::readProof), date(row, DUE))

    private fun readProof(row: JSONObject) = CommitmentProof(value(row, CHANNEL), row.getString("thread"),
        row.getString("message"), row.getString("quote"), row.getLong("at"))

}

private fun text(row: JSONObject, key: String): String? = if (row.isNull(key)) null else row.getString(key)
private fun date(row: JSONObject, key: String): LocalDate? = text(row, key)?.let(LocalDate::parse)

private inline fun <reified T : Enum<T>> value(row: JSONObject, key: String): T {
    val name = row.getString(key)
    return requireNotNull(enumValues<T>().firstOrNull { it.name == name }) { "Unknown commitment value: $key" }
}

private fun <T> rows(list: JSONArray, read: (JSONArray, Int) -> T): List<T> = List(list.length()) { read(list, it) }
