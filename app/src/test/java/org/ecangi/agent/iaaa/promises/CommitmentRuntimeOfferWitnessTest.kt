package org.ecangi.agent.iaaa.promises

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.ecangi.agent.iaaa.deepmemory.FakePhone
import org.ecangi.agent.iaaa.modules.ModuleAuditLog
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Actual async offer entry and persisted state, with no active module lease and no model. */
class CommitmentRuntimeOfferWitnessTest {
    @get:Rule val dir = TemporaryFolder()
    @Test fun anOfferWithNoModuleLeaseCannotReportMessagesAsProcessed() = runBlocking {
        val phone = FakePhone(dir.newFolder("phone"))
        phone.start()
        val registry = ModuleRegistry(File(dir.root,"registry.json"), ModuleAuditLog(File(dir.root,"audit.jsonl")))
        val shared = ModuleRegistry::class.java.getDeclaredField("shared").apply { isAccessible = true }
        val prior = shared.get(null)
        val saved = ScreenPolicy::class.java.getDeclaredField("saved").apply { isAccessible = true }
        val priorSaved = saved.get(null)
        val listenerField = ScreenPolicy::class.java.getDeclaredField("listeners").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val listeners = listenerField.get(null) as CopyOnWriteArrayList<(Boolean) -> Unit>
        val beforeListeners = listeners.toList()
        var scope: CoroutineScope? = null
        try {
            shared.set(null, registry)
            val constructor = CommitmentRuntime::class.java.getDeclaredConstructor(Context::class.java)
                .apply { isAccessible = true }
            val runtime = constructor.newInstance(phone)
            val runningScope = CommitmentRuntime::class.java.getDeclaredField("scope").apply { isAccessible = true }
                .get(runtime) as CoroutineScope
            scope = runningScope
            assertNull("No active module lease", registry.operationGeneration(CommitmentModule.ID))
            assertNotNull("Source itself remains allowed", runtime.states.grant(CommitmentSource.WHATSAPP))
            assertNull(runtime.states.load().reports[CommitmentSource.WHATSAPP])
            runtime.offer(SourceThread(CommitmentChannel.WHATSAPP, "thread", "synthetic", "Synthetic", "",
                listOf(SourceText("m", 1L, true, "Synthetic test text"))))
            withTimeout(5000) { runningScope.coroutineContext[Job]!!.children.toList().forEach { it.join() } }
            assertTrue(runtime.register.load().isEmpty())
            assertNull("No scan ran; source report must not claim a processed message",
                runtime.states.load().reports[CommitmentSource.WHATSAPP])
        } finally {
            scope?.cancel()
            listeners.removeAll { it !in beforeListeners }
            saved.set(null, priorSaved)
            shared.set(null, prior)
            FakePhone.stop()
        }
    }

    @Test fun anAdmittedOfferReportsOnlyActuallyReadMessagesAndAnOfflineOfferReportsZero() = runBlocking {
        val phone = FakeCommitmentPorts(dir.newFolder("admitted"))
        val thread = CommitmentFixtures.chat("Synthetic planning text").copy(channel = CommitmentChannel.WHATSAPP)
        phone.engine().read(thread)
        val seen = phone.states.load().reports[CommitmentSource.WHATSAPP]
        assertEquals(SourceOutcome.PARTIAL, seen?.outcome)
        assertEquals(thread.texts.size, seen?.found)
        phone.online = false
        phone.engine().read(thread)
        val failed = phone.states.load().reports[CommitmentSource.WHATSAPP]
        assertEquals(SourceOutcome.UNAVAILABLE, failed?.outcome)
        assertEquals(0, failed?.found)
    }
}
