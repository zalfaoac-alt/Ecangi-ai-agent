package org.ecangi.agent.iaaa.modules

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ModuleStateFileTest {
    private val dir = Files.createTempDirectory("module-state").toFile()
    private val trail = ModuleAuditLog(File(dir, "audit.jsonl"))
    private fun open() = ModuleStateFile(File(dir, "states.json"), trail)

    @Test fun aNewInstallationHasLostNothing() {
        val state = open()
        assertFalse(state.lost); assertTrue(state.saved.isEmpty()); assertTrue(state.durable)
    }

    @Test fun whatWasSavedIsReadBack() {
        val state = open()
        state.saved["a"] = true; state.saved["b"] = false; state.chosen += "b"
        assertTrue(state.save(byOwner = true))
        val again = open()
        assertEquals(mapOf("a" to true, "b" to false), again.saved.toMap())
        assertEquals(setOf("b"), again.chosen.toSet())
        assertFalse(again.lost)
    }

    @Test fun oneModuleSwitchedOffInTheTrailKeepsOnlyThatOneOff() {
        trail.append("a", "enable", ModuleAuditLog.Outcome.SUCCESS)
        trail.append("b", "enable", ModuleAuditLog.Outcome.SUCCESS)
        trail.append("b", "disable", ModuleAuditLog.Outcome.SUCCESS)
        val state = open()
        assertEquals(setOf("b"), state.chosen.toSet()); assertFalse(state.lost)
    }

    @Test fun hisOffMarkBesideAMissingStateIsALoss() {
        assertTrue(File(dir, "audit.jsonl").mkdirs())
        assertFalse("a folder is no trail", open().lost)
        trailFile().deleteRecursively()
        trailFile().writeText("")
        assertFalse(open().lost)
        open().ownerSwitchedOff()
        assertTrue(open().lost)
    }

    private fun trailFile() = File(dir, "audit.jsonl")

    @Test fun aLinkedStagingFileCannotOverwriteASeparateStoreOrClaimTheDecisionWasSaved() {
        val state = open()
        state.saved["a"] = true
        assertTrue(state.save(byOwner = true))
        val original = File(dir, "states.json").readText()
        val victim = File(dir, "other-store").apply { writeText("unchanged synthetic store") }
        val staging = File(dir, "states.json.tmp")
        Files.createSymbolicLink(staging.toPath(), victim.toPath())
        state.saved["a"] = false
        assertFalse(state.save(byOwner = true))
        assertEquals("unchanged synthetic store", victim.readText())
        assertEquals(original, File(dir, "states.json").readText())
        assertTrue(open().lost)
    }

    @Test fun onlyAnUnsavedDecisionOfHisLeavesTheMark() {
        val state = open(); state.saved["a"] = true
        assertTrue(state.save(byOwner = false))
        val blocked = File(dir, "states.json.tmp"); assertTrue(blocked.mkdirs())
        assertFalse(state.save(byOwner = false)); assertFalse(state.durable)
        assertFalse(open().lost)
        assertFalse(state.save(byOwner = true))
        assertTrue(open().lost); assertTrue(open().saved.isEmpty())
        blocked.delete()
        assertTrue(state.save(byOwner = false))
        assertFalse("saved after all", open().lost)
    }
}
