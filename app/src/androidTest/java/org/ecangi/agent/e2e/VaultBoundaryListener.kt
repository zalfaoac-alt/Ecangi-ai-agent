package org.ecangi.agent.e2e

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.deepmemory.EagleVault
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.CommitGate
import org.junit.runner.Description
import org.junit.runner.notification.RunListener

/** Test-only observer of metadata transitions; no record bytes, keys, owner data, or mutations. */
class VaultBoundaryListener : RunListener() {
    private var original: EagleVault? = null
    private var observer: EagleVault? = null

    override fun testStarted(description: Description) {
        sample("START", description)
        if (description.className == "org.ecangi.agent.e2e.PrivacyDeviceTest" &&
            description.methodName == "eachKindOfDataGoesAloneAndForGood") {
            val v = SecureJson.vault ?: return
            original = v
            observer = UsageMutationObserver(v)
            SecureJson.vault = observer
            Log.i("EAGLE_VAULT_BOUNDARY", "TRACE_ATTACHED")
        }
    }

    override fun testFinished(description: Description) {
        observer?.let {
            if (SecureJson.vault === it) SecureJson.vault = original
            else Log.i("EAGLE_VAULT_BOUNDARY", "TRACE_VAULT_REPLACED")
        }
        original = null
        observer = null
        sample("FINISH", description)
    }

    /** Trace only mutation caller identities and the boolean test-key override; never inspect bytes or keys. */
    private class UsageMutationObserver(private val delegate: EagleVault) : EagleVault by delegate {
        private fun trace(name: String, operation: String) {
            if (name != "usage.json") return
            val frames = Throwable().stackTrace.filter { it.className.startsWith("org.ecangi.agent.") }
                .take(12).joinToString(">") { it.className + "." + it.methodName + ":" + it.lineNumber }
            Log.i("EAGLE_VAULT_BOUNDARY", "USAGE_MUTATION op=$operation testKeyOverride=${DeviceKey.override != null} callers=$frames")
        }

        override fun setAside(name: String, reason: String) {
            trace(name, "setAside")
            delegate.setAside(name, reason)
        }

        override fun remove(name: String) {
            trace(name, "remove")
            delegate.remove(name)
        }

        override fun replaceDamaged(name: String, body: ByteArray, lastGood: ByteArray) {
            trace(name, "replaceDamaged")
            delegate.replaceDamaged(name, body, lastGood)
        }

        override fun store(name: String, body: ByteArray) {
            trace(name, "store")
            delegate.store(name, body)
        }

        override fun storeAll(rows: Map<String, ByteArray>) {
            if ("usage.json" in rows) trace("usage.json", "storeAll")
            delegate.storeAll(rows)
        }

        override fun storeWhen(name: String, body: ByteArray, lastGood: ByteArray?, gate: CommitGate): Boolean {
            trace(name, "storeWhen")
            return delegate.storeWhen(name, body, lastGood, gate)
        }
    }

    private fun sample(phase: String, test: Description) {
        val vault = SecureJson.vault
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val state = runCatching {
            val current = vault?.names()?.contains("usage.json") == true
            val aside = vault?.lastAsideAt("usage.json")
            val sameRoot = vault?.root?.canonicalFile == ctx.filesDir.canonicalFile
            "present=$current aside=${aside != null} unacknowledged=${aside != null && aside > SecureJson.acknowledgedAt}" +
                " appRoot=$sameRoot unavailable=${SecureJson.unavailableRoot != null} damaged=${SecureJson.vaultDamaged}" +
                " held=${SecureJson.restoreHeld} foreign=${SecureJson.vaultForeign}"
        }.getOrElse { "inspectionUnavailable=${it.javaClass.simpleName}" }
        Log.i("EAGLE_VAULT_BOUNDARY", "$phase ${test.className}#${test.methodName} $state")
    }
}
