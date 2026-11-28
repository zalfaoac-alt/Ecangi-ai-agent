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
        val merged = if (k < 0) i.copy(firstSeen = t, lastSeen = t, builds = listOf(build), count = 1)
        else list[k].let { o -> o.copy(count = o.count + 1, lastSeen = t, builds = (o.builds + build).distinct().takeLast(8),
            severity = minOf(o.severity, i.severity), observed = i.observed.ifBlank { o.observed },
            evidence = (o.evidence + i.evidence).distinct().takeLast(MAX_EVIDENCE), traceId = i.traceId.ifBlank { o.traceId },
            cause = if (i.cause.ordinal < o.cause.ordinal) i.cause else o.cause,
            status = if (o.status == Status.VERIFIED_RESOLVED) Status.REOPENED else o.status) }
        if (k < 0) list += merged else list[k] = merged
        write(cap(list)); merged
    }

    /**
     * Rule-based incidents: [stillFailing] = fingerprints the rules found in this run. An open incident of a rule that
     * passed on a newer build than where it was seen moves to VERIFIED_RESOLVED; a crash needs a quiet week on a newer build.
     */
    fun recheck(rulesRun: Set<String>, stillFailing: Set<String>, build: String): Int = synchronized(LOCK) {
        var changed = 0; val t = now()
        val list = read().map { i ->
            val newer = build !in i.builds
            val resolved = i.open && newer && when {
                i.rule in rulesRun -> i.fingerprint !in stillFailing
                i.component == "crash" || i.component == "process" -> t - i.lastSeen >= QUIET_FOR_RESOLVE
                else -> false
            }
            if (resolved) { changed++; i.copy(status = Status.VERIFIED_RESOLVED) }
            else if (i.open && newer && i.status == Status.DETECTED) i.copy(status = Status.VERIFICATION_PENDING) else i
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

    /** A damaged incidents file is moved aside and a new one starts (diagnostics never block the app); key trouble is left as it is. */
    private fun read(): List<Incident> {
        var out = emptyList<Incident>()
        try {
            SecureJson.read(file) { text -> val a = JSONObject(text).getJSONArray("incidents"); out = (0 until a.length()).map { decode(a.getJSONObject(it)) } }
        } catch (e: SecureJson.Damaged) { throw e
        } catch (_: Exception) {
            org.ecangi.agent.iaaa.StorageRecovery.moveAside(file, "diagnostics incidents")
            out = listOf(Incident(Incident.fingerprint("diagnostics", "store-reset"), "diagnostics", "store-reset", Incident.Severity.P3,
                "The diagnostics file was damaged and was set aside", "a readable incidents file", "unreadable; a new one started",
                emptyList(), Incident.Cause.CONFIRMED, firstSeen = now(), lastSeen = now()))
        }
        return out
    }

    private fun write(list: List<Incident>) = SecureJson.write(file, JSONObject().put("v", 1)
        .put("incidents", JSONArray().apply { list.forEach { put(encode(it)) } }).toString())

    private fun encode(i: Incident) = JSONObject().put("fp", i.fingerprint).put("component", i.component).put("rule", i.rule)
        .put("severity", i.severity.name).put("title", i.title).put("expected", i.expected).put("observed", i.observed)
        .put("evidence", JSONArray(i.evidence)).put("cause", i.cause.name).put("status", i.status.name).put("count", i.count)
        .put("first", i.firstSeen).put("last", i.lastSeen).put("builds", JSONArray(i.builds)).put("trace", i.traceId)

    private fun JSONObject.strings(k: String) = (optJSONArray(k) ?: JSONArray()).let { a -> (0 until a.length()).map { a.getString(it) } }

    private fun decode(o: JSONObject) = Incident(o.getString("fp"), o.getString("component"), o.getString("rule"),
        runCatching { Incident.Severity.valueOf(o.getString("severity")) }.getOrDefault(Incident.Severity.P2), o.optString("title"),
        o.optString("expected"), o.optString("observed"), o.strings("evidence"),
        runCatching { Incident.Cause.valueOf(o.getString("cause")) }.getOrDefault(Incident.Cause.UNKNOWN),
        runCatching { Status.valueOf(o.getString("status")) }.getOrDefault(Status.DETECTED), o.optInt("count", 1),
        o.optLong("first"), o.optLong("last"), o.strings("builds"), o.optString("trace"))
}
