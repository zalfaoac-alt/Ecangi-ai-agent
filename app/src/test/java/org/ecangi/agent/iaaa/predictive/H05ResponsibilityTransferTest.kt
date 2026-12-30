package org.ecangi.agent.iaaa.predictive

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.creative.InsightModule
import org.ecangi.agent.iaaa.modules.ModuleAuditLog
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.predictive.PredictiveFixture.Companion.signal
import org.ecangi.agent.iaaa.promises.CommitmentConsent
import org.ecangi.agent.iaaa.promises.CommitmentModule
import org.ecangi.agent.iaaa.promises.CommitmentStateStore
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class H05ResponsibilityTransferTest {
    @get:Rule val dir = TemporaryFolder()
    @After fun resume() = ScreenPolicy.resume(byOwner = true)

    @Test fun transferToCommitmentAfterResponsibilityReadMustRejectOldPredictiveAlert() {
        runBlocking { transfer(initial = false) }
    }

    @Test fun transferBackToPredictiveAfterResponsibilityReadMustRetryRatherThanFinish() {
        runBlocking { transfer(initial = true) }
    }

    private suspend fun transfer(initial: Boolean) {
        val states = CommitmentStateStore(dir.root)
        fun configure(on: Boolean) = synchronized(ScreenPolicy) {
            states.change { it.copy(settings = it.settings.copy(on = on)) }
        }
        configure(initial)
        val registry = ModuleRegistry(File(dir.root, "modules.json"), ModuleAuditLog(File(dir.root, "audit.jsonl")))
        val fake = FakeEvidence()
        val row = signal("synthetic duty", 0)
        fake.promises = { listOf(row) }
        var armed = false
        val evidence = object : PredictiveEvidence by fake {
            override fun revision() = fake.revision() + listOf(CommitmentConsent.version(null),
                registry.generationIfEnabled(CommitmentModule.ID) ?: -1L)
            override fun commitmentsFollowed(): Boolean {
                val followed = registry.isEnabled(CommitmentModule.ID) && states.load().settings.on
                if (armed) { armed = false; configure(!initial) }
                return followed
            }
        }
        val prefs = FakePrefs()
        val store = PredictiveConsentStore(prefs.prefs, File(dir.root, "revoked"))
        val device = FakeDevice()
        val runtime = PredictiveRuntime(store, device, evidence) { registry }
        registry.register(PredictiveModule(runtime))
        listOf(InsightModule.ID, PROMISES_SOURCE, CommitmentModule.ID).forEach { registry.register(SourceModule(it)) }
        registry.rows.value.forEach { check(registry.setEnabled(it.id, true, confirmed = true)) }
        assertTrue(runtime.configure(registry, promises = true, radar = false, daily = true))
        val token = runtime.consent.value.token
        val result = requireNotNull(runtime.scan(registry, token, true))
        assertEquals(1, result.batch.commitmentIds.size)
        armed = true
        val outcome = runCatching { runtime.notify(registry, result) }
        assertFalse(armed)
        assertEquals(!initial, states.load().settings.on)
        assertTrue(outcome.exceptionOrNull() is PredictiveEvidenceChanged)
        assertEquals(0, device.alertAttempts)
        assertTrue(store.notified().isEmpty())
        runtime.notify(registry, requireNotNull(runtime.scan(registry, token, true)))
        assertEquals(if (initial) 1 else 0, device.alertAttempts)
    }
}
