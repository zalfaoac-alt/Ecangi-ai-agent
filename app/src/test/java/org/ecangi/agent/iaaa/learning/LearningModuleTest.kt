package org.ecangi.agent.iaaa.learning

import org.ecangi.agent.iaaa.modules.ModuleAuditLog
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LearningModuleTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun registry() = ModuleRegistry(File(tmp.root, "s.json"), ModuleAuditLog(File(tmp.root, "a.jsonl")))
        .also { it.register(LearningModule()); it.enableByDefault(LearningModule.ID) }

    @Test fun theModelGetsNoToolAndNoPermissionFromLearning() {
        val m = LearningModule()
        assertTrue(m.tools.isEmpty() && m.toolPermissions.isEmpty() && m.androidPermissions.isEmpty())
        assertTrue(registry().enabledTools().isEmpty())
    }

    @Test fun itIsOnByDefaultAndHisSwitchOffSurvivesARestart() {
        val r = registry()
        assertTrue(r.isEnabled(LearningModule.ID))
        assertTrue(r.setEnabled(LearningModule.ID, false))
        assertFalse(registry().isEnabled(LearningModule.ID))
        assertEquals("learning", LearningModule.ID)
    }
}
