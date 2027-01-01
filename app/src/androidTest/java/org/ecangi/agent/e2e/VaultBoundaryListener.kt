package org.ecangi.agent.e2e

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.junit.runner.Description
import org.junit.runner.notification.RunListener

/** Test-only observer of metadata transitions; no record bytes, keys, owner data, or mutations. */
class VaultBoundaryListener : RunListener() {
    override fun testStarted(description: Description) = sample("START", description)
    override fun testFinished(description: Description) = sample("FINISH", description)

    private fun sample(phase: String, test: Description) {
        val vault = SecureJson.vault
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val state = runCatching {
            val current = vault?.load("usage.json") != null
            val aside = vault?.lastAsideAt("usage.json")
            val sameRoot = vault?.root?.canonicalFile == ctx.filesDir.canonicalFile
            "present=$current aside=${aside != null} unacknowledged=${aside != null && aside > SecureJson.acknowledgedAt}" +
                " appRoot=$sameRoot unavailable=${SecureJson.unavailableRoot != null} damaged=${SecureJson.vaultDamaged}" +
                " held=${SecureJson.restoreHeld} foreign=${SecureJson.vaultForeign}"
        }.getOrElse { "inspectionUnavailable=${it.javaClass.simpleName}" }
        Log.i("EAGLE_VAULT_BOUNDARY", "$phase ${test.className}#${test.methodName} $state")
    }
}
