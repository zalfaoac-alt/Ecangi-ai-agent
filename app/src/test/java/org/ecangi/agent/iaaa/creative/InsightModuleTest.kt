package org.ecangi.agent.iaaa.creative

import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.governance.ActionGate
import org.ecangi.agent.iaaa.governance.ApprovalPolicy
import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class InsightModuleTest {
    @get:Rule val dir = TemporaryFolder()

    private fun module(): InsightModule {
        val memory = SovereignMemory(MemoryStore(File(dir.root, "m.json")), MemoryStore(File(dir.root, "t.json")))
        return InsightModule({ memory }, { error("engine is not needed here") })
    }

    @Test fun theModuleExposesExactlyItsTwoToolsAndNeedsNoAndroidPermission() {
        val m = module()
        assertEquals(setOf("creative_insight", "insight_feedback"), m.toolPermissions.keys)
        assertEquals(m.tools.map { it.definition.name }.toSet(), m.toolPermissions.keys)
        assertTrue(m.androidPermissions.isEmpty() && m.risk == ModuleRisk.LOW)
        assertTrue(m.toolPermissions.values.all { it == ToolPermission.READ_ONLY })
    }

    @Test fun everyToolIsClassifiedByTheCentralGateAndTheVerdictToolIsGuardedAgainstPageOrders() {
        assertEquals(ActionGate.Category.READ, ActionGate.categoryOf("creative_insight"))
        assertEquals(ActionGate.Category.DEVICE_REVERSIBLE, ActionGate.categoryOf("insight_feedback"))
        assertNotNull(ApprovalPolicy.tierOf("insight_feedback"))
        assertTrue(ApprovalPolicy.asksFirst("insight_feedback", outsideContentSeen = true))
        assertNull(ApprovalPolicy.tierOf("creative_insight"))
    }

    @Test fun aFeedbackVerdictIsStoredInTheOwnersMemoryAndOrdersLaterIdeas() = kotlinx.coroutines.runBlocking {
        val memory = SovereignMemory(MemoryStore(File(dir.root, "m2.json")), MemoryStore(File(dir.root, "t2.json")))
        val store = MemoryFeedbackStore(memory)
        assertEquals(0.0, store.weight("subscription box", ""), 0.0)
        store.record(OwnerFeedback("subscription box", approved = true, usefulness = 5))
        assertTrue(store.weight("subscription box", "") > 0.0)
        assertTrue(memory.recallAll().any { it.key.startsWith(MemoryFeedbackStore.PREFIX) })
    }
    @Test fun feedbackSnapshotIsStableAndUsesTheSameWeights() = kotlinx.coroutines.runBlocking {
        val memory = SovereignMemory(MemoryStore(File(dir.root, "snapshot.json")),
            MemoryStore(File(dir.root, "snapshot-trash.json")))
        val store = MemoryFeedbackStore(memory)
        store.record(OwnerFeedback("prediction-one", "category", approved = true))
        val snapshot = store.snapshot()
        assertEquals(store.weight("prediction-one", "category"), snapshot.weight("prediction-one", "category"), 0.0)
        store.record(OwnerFeedback("prediction-one", "category", approved = false))
        assertTrue(snapshot.weight("prediction-one", "category") > 0.0)
        assertTrue(store.weight("prediction-one", "category") < 0.0)
    }
}
