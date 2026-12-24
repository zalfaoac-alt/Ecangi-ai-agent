package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.composio.ComposioModule
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleAuditLog
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The permit every round of the running engine writes under. */
class CommitmentRuntimeTest {
    @get:Rule val folder = TemporaryFolder()

    private class Plain(override val id: String) : AgentModule {
        override val name = id
        override val description = id
        override val risk = ModuleRisk.LOW
        override val androidPermissions = emptyList<String>()
        override val tools = emptyList<NativeTool>()
        override val toolPermissions = emptyMap<String, ToolPermission>()
        override fun start() = Unit
        override fun stop() = Unit
    }

    private fun registry() = ModuleRegistry(File(folder.root, "modules.json"),
        ModuleAuditLog(File(folder.root, "audit.jsonl"))).also { registry ->
        listOf(CommitmentModule.ID, ComposioModule.ID).forEach { registry.register(Plain(it)) }
        registry.setEnabled(CommitmentModule.ID, true)
    }

    @Test fun switchingItOffAndOnAgainEndsTheOldRoundForGood() {
        val registry = registry()
        val lease = checkNotNull(PromisePublication.admit(registry, CommitmentModule.ID) { true })
        assertTrue(lease.active())
        registry.setEnabled(CommitmentModule.ID, false)
        registry.setEnabled(CommitmentModule.ID, true)
        assertFalse(lease.active())
        assertThrows(PromiseScan.Unavailable::class.java) { lease.publish({}, { error("must not write") }) }
    }

    @Test fun itDoesNotDependOnTheMailConnectorAndStopEndsIt() {
        val registry = registry()
        assertNull("mail is off", PromisePublication.admit(registry) { true })
        val lease = checkNotNull(PromisePublication.admit(registry, CommitmentModule.ID) { true })
        registry.invalidateForStop()
        assertFalse(lease.active())
    }
}
