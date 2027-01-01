package org.ecangi.agent.iaaa.diag

import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.diag.Incident.Status
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Phase 5A: incidents kept on the phone only, encrypted (SecureJson), capped. The same cause is one incident with a
 * count; a higher severity raises it (a P0 is never hidden); a resolved cause that comes back is REOPENED. A new build
 * never closes an incident by itself: an incident found by a rule closes only when that rule passes again on a newer
 * build; a crash closes only after a week on a newer build without it coming back.
 */
class IncidentStore(private val file: File, private val now: () -> Long = System::currentTimeMillis) {
    companion object {
        const val MAX = 200
        const val MAX_EVIDENCE = 12
        const val QUIET_FOR_RESOLVE = 7L * 24 * 60 * 60_000
        private val LOCK = Any()
    }

    fun all(): List<Incident> = synchronized(LOCK) { read() }

    fun record(i: Incident, build: String): Incident = synchronized(LOCK) {
        val list = read().toMutableList(); val t = now()
        val k = list.indexOfFirst { it.fingerprint == i.fingerprint }
        val merged = if (k < 0) i.copy(firstSeen = t, lastSeen = t, builds = listOf(build), count = 1).moved(i.status, t, build)
        else list[k].let { o -> o.copy(count = o.count + 1, lastSeen = t, builds = (o.builds + build).distinct().takeLast(8),
            severity = minOf(o.severity, i.severity), observed = i.observed.ifBlank { o.observed },
            evidence = (o.evidence + i.evidence).distinct().takeLast(MAX_EVIDENCE), traceId = i.traceId.ifBlank { o.traceId },
            cause = if (i.cause.ordinal < o.cause.ordinal) i.cause else o.cause)
            .let { if (o.status == Status.VERIFIED_RESOLVED) it.moved(Status.REOPENED, t, build) else it } }
        val clean = Sanitize.incident(merged)
        if (k < 0) list += clean else list[k] = clean
        write(cap(list)); clean
    }

    /**
     * Rule-based incidents: [stillFailing] = fingerprints the rules found in this run. An open incident of a rule that
     * passed on a newer build than where it was seen moves to VERIFIED_RESOLVED; a crash needs a quiet week on a
     * newer build.
     * [proven] = fingerprints of a state outside the code (a service, a file, free space) that was measured again and
     * is
     * good now: that needs no newer build, because the measurement itself is the proof.
     */
    fun recheck(rulesRun: Set<String>, stillFailing: Set<String>, build: String, subjects: Set<String>? = null,
                lineage: BuildLineage? = null, proven: Set<String> = emptySet()): Int = synchronized(LOCK) {
        var changed = 0; val t = now()
        val list = read().map { i ->
            // R7.3: only a build from the approved line whose history contains every build where it was seen can
            // verify a fix.
            val newer = lineage?.descendsFrom(build, i.builds) == true
            val gone = subjects != null && i.subject.isNotBlank() && i.subject !in subjects
            val passed = i.rule in rulesRun && i.fingerprint !in stillFailing
            val next = when {
                !i.open -> i.status
                i.fingerprint in proven && i.fingerprint !in stillFailing -> Status.VERIFIED_RESOLVED
                !newer -> i.status
                passed && gone -> Status.INSUFFICIENT_EVIDENCE            // the symptom vanished with its evidence: not a verified fix
                passed -> Status.VERIFIED_RESOLVED
                (i.component == "crash" || i.component == "process") && t - i.lastSeen >= QUIET_FOR_RESOLVE -> Status.VERIFIED_RESOLVED
                i.status == Status.DETECTED -> Status.VERIFICATION_PENDING
                else -> i.status
            }
            if (next != i.status) changed++
            if (next == i.status) i else i.moved(next, t, build)
        }
        write(list); changed
    }

    private fun cap(list: List<Incident>): List<Incident> {
        if (list.size <= MAX) return list
        val closed = list.filter { !it.open }.sortedBy { it.lastSeen }
        val drop = (closed + list.filter { it.open }.sortedWith(compareByDescending<Incident> { it.severity }.thenBy { it.lastSeen }))
            .take(list.size - MAX).toSet()
        return list - drop
    }

    /** Damage is handled by SecureJson: a broken file is set aside and a new one starts; key trouble leaves it untouched (Damaged). */
    private fun read(): List<Incident> {
        var out = emptyList<Incident>()
        SecureJson.read(file) { text -> val a = JSONObject(text).getJSONArray("incidents"); out = (0 until a.length()).map { decode(a.getJSONObject(it)) } }
        return out
    }

    private fun write(list: List<Incident>) = SecureJson.write(file, JSONObject().put("v", 1)
        .put("incidents", JSONArray().apply { list.forEach { put(encode(it)) } }).toString())

    /** F07: the persistence boundary — every text field is sanitized here, whatever the caller did (encryption is not redaction). */
    private fun encode(i: Incident) = JSONObject().put("fp", i.fingerprint).put("component", Sanitize.text(i.component, 40)).put("rule", Sanitize.text(i.rule, 60))
        .put("severity", i.severity.name).put("title", Sanitize.text(i.title, 200)).put("expected", Sanitize.text(i.expected, 300))
        .put("observed", Sanitize.text(i.observed, 300)).put("evidence", JSONArray(i.evidence.map { Sanitize.text(it, 300) }))
        .put("cause", i.cause.name).put("status", i.status.name).put("count", i.count)
        .put("first", i.firstSeen).put("last", i.lastSeen).put("builds", JSONArray(i.builds.map { Sanitize.text(it, 60) }))
        .put("trace", Sanitize.text(i.traceId, 64)).put("subject", Sanitize.text(i.subject, 64))
        .put("history", JSONArray(i.history.map { JSONObject().put("status", it.status.name).put("at", it.at)
            .put("build", Sanitize.text(it.build, 60)) }))

    private fun JSONObject.strings(k: String) = (optJSONArray(k) ?: JSONArray()).let { a -> (0 until a.length()).map { a.getString(it) } }

    private fun decode(o: JSONObject) = Incident(o.getString("fp"), o.getString("component"), o.getString("rule"),
        runCatching { Incident.Severity.valueOf(o.getString("severity")) }.getOrDefault(Incident.Severity.P2), o.optString("title"),
        o.optString("expected"), o.optString("observed"), o.strings("evidence"),
        runCatching { Incident.Cause.valueOf(o.getString("cause")) }.getOrDefault(Incident.Cause.UNKNOWN),
        runCatching { Status.valueOf(o.getString("status")) }.getOrDefault(Status.DETECTED), o.optInt("count", 1),
        o.optLong("first"), o.optLong("last"), o.strings("builds"), o.optString("trace"), o.optString("subject"),
        (o.optJSONArray("history") ?: JSONArray()).let { a -> (0 until a.length()).mapNotNull { n -> runCatching {
            a.getJSONObject(n).let { Incident.Step(Status.valueOf(it.getString("status")), it.getLong("at"), it.optString("build")) }
        }.getOrNull() } })
}
