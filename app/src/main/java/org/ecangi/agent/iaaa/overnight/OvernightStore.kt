package org.ecangi.agent.iaaa.overnight

import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.StorageRecovery
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Tonight's plan: the task ids waiting for the night, the night in progress, the lease of the last overnight step and
 * the last night's outcome. It holds only ids, times, counts and reason codes: the owner's instructions and the
 * findings stay sealed in the overnight task store. Every change is written atomically; an unreadable file is set
 * aside (never overwritten) and the owner is told by [StorageRecovery].
 */
class OvernightStore(private val file: File) {
    data class Night(val startedAt: Long, val steps: Int, val spendAtStart: Long?,
                     val provider: String = SpendMeter.DEEPSEEK)

    data class Last(
        val ids: List<String>,
        val reason: String,
        val startedAt: Long,
        val endedAt: Long,
        val steps: Int,
        val spendMicros: Long?,
        val provider: String = SpendMeter.DEEPSEEK,
    )

    data class Snapshot(
        val queue: List<String> = emptyList(),
        val night: Night? = null,
        val lease: String? = null,
        val last: Last? = null,
        val providers: Map<String, String> = emptyMap(),
    )

    /** For the screens: a plan that can neither be read nor set aside is shown as none. */
    fun snapshot(): Snapshot =
        try { read() } catch (_: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) { Snapshot() }

    fun enqueue(id: String, provider: String? = null) = change {
        val providers = if (provider == null) it.providers - id else it.providers + (id to provider)
        it.copy(queue = it.queue.filter { queued -> queued != id } + id, providers = providers)
    }

    /** True when [id] was waiting and is now removed. */
    fun remove(id: String): Boolean = synchronized(LOCK) {
        val state = read()
        val found = id in state.queue
        if (found) write(state.copy(queue = state.queue.filter { queued -> queued != id },
            providers = state.providers - id))
        found
    }

    fun beginNight(at: Long, spend: Long?, provider: String = SpendMeter.DEEPSEEK) =
        change { it.copy(night = Night(at, 0, spend, provider)) }
    fun setLease(lease: String) = change { it.copy(lease = lease) }
    fun countStep() = change { state -> state.copy(night = state.night?.let { it.copy(steps = it.steps + 1) }) }

    /** Closes the night: the outcome is kept for the morning brief and [keep] stays queued for the next night. */
    fun finish(last: Last, keep: List<String>) = change {
        it.copy(queue = keep, night = null, last = last, providers = it.providers.filterKeys { id -> id in keep })
    }

    private fun change(modify: (Snapshot) -> Snapshot) = synchronized(LOCK) { write(modify(read())) }

    private fun read(): Snapshot {
        if (!file.exists()) return Snapshot()
        return runCatching { parse(JSONObject(file.readText())) }.getOrElse {
            StorageRecovery.keepOrRefuse(file, tr("ملف خطة الليل"))
            Snapshot()
        }
    }

    private fun write(state: Snapshot) = StorageRecovery.writeAtomically(file, serialize(state).toString())

    private companion object {
        val LOCK = Any()
        const val QUEUE = "queue"
        const val PROVIDERS = "providers"
        const val NIGHT = "night"
        const val LEASE = "lease"
        const val LAST = "last"
        const val IDS = "ids"
        const val REASON = "reason"
        const val STARTED = "started_at"
        const val ENDED = "ended_at"
        const val STEPS = "steps"
        const val SPEND = "spend_micros"
        const val PROVIDER = "provider"

        fun parse(root: JSONObject): Snapshot {
            val night = root.optJSONObject(NIGHT)?.let { n ->
                Night(n.getLong(STARTED), n.getInt(STEPS), optLong(n, SPEND),
                    n.optString(PROVIDER).ifEmpty { SpendMeter.DEEPSEEK })
            }
            val last = root.optJSONObject(LAST)?.let { l ->
                Last(strings(l.getJSONArray(IDS)), l.getString(REASON), l.getLong(STARTED), l.getLong(ENDED),
                    l.getInt(STEPS), optLong(l, SPEND),
                    l.optString(PROVIDER).ifEmpty { SpendMeter.DEEPSEEK })
            }
            val queue = strings(root.getJSONArray(QUEUE))
            val bindings = root.optJSONObject(PROVIDERS)
            val providers = queue.mapNotNull { id ->
                (bindings?.opt(id) as? String)?.takeIf { it.isNotBlank() }?.let { id to it }
            }.toMap()
            return Snapshot(queue, night, root.optString(LEASE).ifEmpty { null }, last, providers)
        }

        fun serialize(state: Snapshot): JSONObject {
            val root = JSONObject().put(QUEUE, JSONArray(state.queue)).put(LEASE, state.lease.orEmpty())
                .put(PROVIDERS, JSONObject(state.providers))
            state.night?.let { n ->
                root.put(NIGHT, JSONObject().put(STARTED, n.startedAt).put(STEPS, n.steps).put(SPEND, n.spendAtStart)
                    .put(PROVIDER, n.provider))
            }
            state.last?.let { l ->
                root.put(LAST, JSONObject().put(IDS, JSONArray(l.ids)).put(REASON, l.reason)
                    .put(STARTED, l.startedAt).put(ENDED, l.endedAt).put(STEPS, l.steps).put(SPEND, l.spendMicros)
                    .put(PROVIDER, l.provider))
            }
            return root
        }

        fun strings(list: JSONArray): List<String> = (0 until list.length()).map { list.getString(it) }

        fun optLong(obj: JSONObject, key: String): Long? =
            if (obj.has(key) && !obj.isNull(key)) obj.getLong(key) else null
    }
}
