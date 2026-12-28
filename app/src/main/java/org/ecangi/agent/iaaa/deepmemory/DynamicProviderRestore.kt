package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.provider.DynamicProviderRegistry
import org.ecangi.agent.iaaa.provider.list
import org.json.JSONArray
import org.json.JSONObject

/** Provider settings within a restore: their storage may fail on its own, and the rest of his memory still returns. */
internal object DynamicProviderRestore {
    private const val UNREADABLE = "unreadable"

    fun unreadable(registry: DynamicProviderRegistry?) =
        registry != null && runCatching { registry.list() }.isFailure

    /** What was here before a restore. Storage that cannot be opened is noted and does not hold up his memory. */
    fun before(registry: DynamicProviderRegistry?): JSONObject =
        if (unreadable(registry)) JSONObject().put(UNREADABLE, true) else DynamicProviderBackup.baseline(registry)

    /** Checks a restore that began with [before]. */
    fun verify(
        registry: DynamicProviderRegistry?, rows: JSONArray, before: JSONObject? = null
    ): DynamicProviderBackup.Result = when {
        rows.length() == 0 && before == null -> DynamicProviderBackup.Result()
        unreadable(registry) -> DynamicProviderBackup.Result(unreadable = true,
            missing = if (before != null && !before.has(UNREADABLE)) maxOf(1, before.length()) else 0)
        before?.has(UNREADABLE) != true -> DynamicProviderBackup.verify(registry, rows, before)
        else -> {
            // Opened only since then: what stood in it is unknown, but every incoming entry must be there now.
            val here = registry?.list().orEmpty().map { it.id }.toSet()
            val (kept, missing) = DynamicProviderRegistry.parseSettings(rows).partition { it.id in here }
            DynamicProviderBackup.Result(kept = kept.size, missing = missing.size)
        }
    }
}
