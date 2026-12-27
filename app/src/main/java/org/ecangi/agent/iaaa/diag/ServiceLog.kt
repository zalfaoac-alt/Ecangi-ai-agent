package org.ecangi.agent.iaaa.diag

import org.ecangi.agent.iaaa.StorageRecovery
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** What is known of one service from real use: when it last worked, and the failures in a row since then. */
internal data class ServiceState(val service: Service, val worked: Long = 0, val failures: Int = 0, val since: Long = 0,
                                 val failed: Long = 0, val fault: Fault? = null) {
    fun worked(at: Long) = copy(worked = at, failures = 0, since = 0, fault = null)
    fun failed(at: Long, why: Fault) = copy(failures = (failures + 1).coerceAtMost(MOST), since = if (failures == 0) at else since,
        failed = at, fault = why)

    private companion object { const val MOST = 9_999 }
}

/** The state of each service, sealed on the phone. Times and counts only: never a request, an answer or a key. */
internal class ServiceLog(private val file: File) {
    private val lock = StorageRecovery.lockOf(file)

    /** Throws when the record is there and cannot be opened now: unknown is not the same as nothing wrong. */
    fun all(): List<ServiceState> = synchronized(lock) { read() }

    /**
     * false = not kept. A success that changes nothing is written at most once in [QUIET_MS], so a busy hour does not
     * wear the storage; the first success after a failure is always written.
     */
    fun note(service: Service, fault: Fault?, at: Long): Boolean = synchronized(lock) {
        val before = runCatching { read() }.getOrNull() ?: return@synchronized false
        val old = before.firstOrNull { it.service == service } ?: ServiceState(service)
        val steady = fault == null && old.failures == 0 && old.worked > 0
        if (steady && at - old.worked in 0 until QUIET_MS) return@synchronized true
        val new = if (fault == null) old.worked(at) else old.failed(at, fault)
        val kept = (before.filter { it.service != service } + new).sortedByDescending { maxOf(it.worked, it.failed) }.take(MOST)
        runCatching { SecureJson.write(file, JSONObject().put("services", JSONArray(kept.map(::encode))).toString()) }.isSuccess
    }

    private fun read(): List<ServiceState> {
        var out = emptyList<ServiceState>()
        SecureJson.read(file) { text ->
            val rows = JSONObject(text).getJSONArray("services")
            out = List(rows.length()) { decode(rows.getJSONObject(it)) }
        }
        return out
    }

    private fun encode(s: ServiceState) = JSONObject().put("kind", s.service.kind.name).put("name", s.service.name)
        .put("worked", s.worked).put("failures", s.failures).put("since", s.since).put("failed", s.failed)
        .put("fault", s.fault?.name ?: "")

    private fun decode(o: JSONObject) = ServiceState(Service(Service.Kind.valueOf(o.getString("kind")), o.optString("name")),
        o.optLong("worked"), o.optInt("failures"), o.optLong("since"), o.optLong("failed"),
        Fault.entries.firstOrNull { it.name == o.optString("fault") })

    companion object {
        const val NAME = "services.json"
        const val QUIET_MS = 10 * 60_000L
        const val MOST = 60
    }
}
