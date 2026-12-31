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

    fun current(context: Context, expected: String): () -> Boolean {
        val privacy = StrictLocal.generation
        val stops = ScreenPolicy.stops
        return {
            !ScreenPolicy.stopped.get() && ScreenPolicy.stops == stops &&
                !StrictLocal.on() && StrictLocal.generation == privacy &&
                !MemoryBackup.restorePending(context) && token(context) == expected
        }
    }
}
