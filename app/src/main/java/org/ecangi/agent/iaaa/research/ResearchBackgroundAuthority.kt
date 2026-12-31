package org.ecangi.agent.iaaa.research

import android.content.Context
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.ecangi.agent.iaaa.governance.StrictLocal
import org.ecangi.agent.iaaa.provider.DynamicProviderRegistry
import org.ecangi.agent.iaaa.provider.FreeProviderPolicy
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import java.security.MessageDigest

/** A saved authorization is specific to the owner's provider and privacy choices. */
internal object ResearchBackgroundAuthority {
    fun token(context: Context): String {
        val policy = FreeProviderPolicy(context)
        val profiles = DynamicProviderRegistry(context).readView { rows ->
            JSONArray().apply {
                rows.sortedBy { it.id }.forEach {
                    put(JSONArray().put(it.id).put(it.revision).put(it.enabled).put(it.paid).put(it.eligible))
                }
            }
        }
        val material = JSONArray().put(policy.mode.name).put(policy.generation)
            .put(policy.paidIdentity()).put(profiles).toString()
        return MessageDigest.getInstance("SHA-256").digest(material.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    /** For a research he asks to go on: his choices as they are now, or null while one of them forbids it. */
    fun ownerAllows(context: Context): String? {
        ScreenPolicy.attach(context)
        StrictLocal.install(context)
        return token(context).takeIf { current(context, it)() }
    }

    fun current(context: Context, expected: String): () -> Boolean {
        return standing(expected, { listOf(ScreenPolicy.ownerStops, StrictLocal.generation) },
            { ScreenPolicy.stopped.get() || StrictLocal.on() || MemoryBackup.restorePending(context) }) { token(context) }
    }

    /**
     * True while no Stop or privacy change has come since now, nothing forbids the work, and his choices are the
     * same.
     */
    internal fun standing(expected: String, changes: () -> List<Any>, forbidden: () -> Boolean,
                          token: () -> String): () -> Boolean {
        val atStart = changes()
        return { !forbidden() && changes() == atStart && token() == expected }
    }
}
