package org.ecangi.agent.iaaa.modules

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.file.Files
import org.json.JSONObject

class ModuleAuditLogTest {
    @Test fun recordsOnlyFixedMetadataKeysAndNeverPayload() {
        val file = Files.createTempFile("module-audit", ".jsonl").toFile()
        val log = ModuleAuditLog(file, clock = { 1234L })
        log.append("module.one", "enable", ModuleAuditLog.Outcome.SUCCESS)
        val line = JSONObject(file.readText().trim())
        assertEquals(setOf("time", "module", "action", "result"), line.keys().asSequence().toSet())
        assertEquals(1234L, line.getLong("time"))
        assertEquals("success", line.getString("result"))
        assertEquals(1, log.read().size)
    }

    @Test fun auditLogRotatesOldestRecordsUnderByteBudget() {
        val file = Files.createTempFile("bounded-audit", ".jsonl").toFile()
        var tick = 0L
        val log = ModuleAuditLog(file, maxBytes = 512, clock = { ++tick })
        repeat(50) { log.append("module.$it", "disable", ModuleAuditLog.Outcome.SUCCESS) }
        assertTrue(file.length() <= 512L)
        val read = log.read()
        assertTrue(read.isNotEmpty())
        assertTrue(read.size < 50)
        assertEquals("module.49", read.last().module)
    }

    @Test fun invalidActionAndModuleIdAreRejected() {
        val file = Files.createTempFile("audit-invalid", ".jsonl").toFile()
        val log = ModuleAuditLog(file)
        try { log.append("private notification content", "enable", ModuleAuditLog.Outcome.SUCCESS)
            fail("Raw content must not become audit metadata")
        } catch (_: IllegalArgumentException) {}
        try { log.append("safe", "full_screen_dump", ModuleAuditLog.Outcome.SUCCESS)
            fail("Only fixed action names may be logged")
        } catch (_: IllegalArgumentException) {}
    }

    @Test fun aDamagedLineIsSkippedAndTheOldestLeaveFirst() {
        val file = java.io.File(java.nio.file.Files.createTempDirectory("trail").toFile(), "audit.jsonl")
        val log = ModuleAuditLog(file, maxBytes = 256)
        repeat(9) { log.append("module$it", "enable", ModuleAuditLog.Outcome.SUCCESS) }
        assertTrue(file.length() <= 256)
        assertEquals("module8", log.read().last().module)
        file.appendText("{damaged\n")
        assertEquals("module8", log.read().last().module)
        assertTrue(runCatching { log.append("module", "unknown", ModuleAuditLog.Outcome.SUCCESS) }.isFailure)
    }
}
