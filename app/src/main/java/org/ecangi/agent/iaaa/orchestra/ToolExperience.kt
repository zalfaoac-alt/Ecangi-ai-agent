package org.ecangi.agent.iaaa.orchestra

import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONObject
import java.io.File

/**
 * What Eagle saw each outside tool do on this phone: how often it answered, how often it failed, how fast. Numbers
 * only, never arguments, results or the owner's words. It orders proposals; it never grants permission, never raises
 * a colour and never removes an approval.
 */
internal class ToolExperience(private val file: File, private val clock: () -> Long = System::currentTimeMillis) {
    data class Record(val good: Int, val bad: Int, val badInARow: Int, val at: Long, val millis: Long) {
        val total: Int get() = good + bad
    }

    private var rows: LinkedHashMap<String, Record>? = null

    @Synchronized fun of(key: String): Record? =
        load()[key]?.takeIf { clock() - it.at in 0..KEEP_MS }

    /** Three failures one after the other, the last within the hour: offered only after everything else. */
    fun resting(key: String): Boolean =
        of(key)?.let { it.badInARow >= REST_AFTER && clock() - it.at < REST_MS } == true

    /** Smoothed share of good answers; a tool never used sits in the middle, neither trusted nor punished. */
    fun reliability(key: String): Double = of(key).let { r ->
        ((r?.good ?: 0) + 1.0) / ((r?.total ?: 0) + 2.0)
    }

    @Synchronized fun record(key: String, good: Boolean, millis: Long?) {
        val all = load()
        val before = of(key) ?: Record(0, 0, 0, 0, 0)
        val halve = before.total >= WINDOW   // old experience fades instead of outvoting what happens now
        val base = if (halve) before.copy(good = before.good / 2, bad = before.bad / 2) else before
        val speed = millis?.takeIf { it in 1..SLOWEST_MS }
        all.remove(key)
        all[key] = Record(
            base.good + (if (good) 1 else 0), base.bad + (if (good) 0 else 1),
            if (good) 0 else base.badInARow + 1, clock(),
            if (speed == null) base.millis else if (base.millis == 0L) speed else (base.millis + speed) / 2
        )
        while (all.size > MAX_ROWS) all.remove(all.keys.first())
        // A lost record costs a little ordering, never an action: the call it describes is already over.
        runCatching { SecureJson.write(file, encode(all)) }
    }

    private fun load(): LinkedHashMap<String, Record> = rows
        ?: (runCatching { SecureJson.text(file)?.let(::decode) }.getOrNull() ?: LinkedHashMap()).also { rows = it }

    companion object {
        const val FILE = "tool_experience.json"
        const val MAX_ROWS = 300
        private const val WINDOW = 40
        private const val REST_AFTER = 3
        private const val HOUR_MS = 3_600_000L
        private const val REST_MS = HOUR_MS
        private const val KEEP_MS = 90 * 24 * HOUR_MS
        /** Longer than this is somebody reading an approval card, not the tool. */
        private const val SLOWEST_MS = 30_000L

        private fun encode(rows: Map<String, Record>): String = JSONObject().apply {
            rows.forEach { (k, r) -> put(k, JSONObject().put("good", r.good).put("bad", r.bad)
                .put("row", r.badInARow).put("at", r.at).put("ms", r.millis)) }
        }.toString()

        private fun decode(text: String): LinkedHashMap<String, Record> {
            val root = JSONObject(text)
            val found = root.keys().asSequence().toList().mapNotNull { k -> root.optJSONObject(k)?.let { k to it } }
                .map { (k, o) -> k to Record(o.optInt("good"), o.optInt("bad"), o.optInt("row"), o.optLong("at"),
                    o.optLong("ms")) }
            return found.sortedBy { it.second.at }.toMap(LinkedHashMap())
        }
    }
}
