package org.ecangi.agent.iaaa.selfcheck

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditSpendLedgerTest {
    @Test fun reservationsAndSpendAreSharedAcrossRestartsAndProviders() {
        val root = Files.createTempDirectory("eagle-audit-budget").toFile()
        try {
            val file = root.resolve("ledger.json")
            val first = AuditSpendLedger(file)
            val second = AuditSpendLedger(file)
            val ticket = first.reserve(mapOf("deepseek" to 12_000_000L, "composio" to 3_000_000L))
            requireNotNull(ticket)
            assertNull(second.reserve(mapOf("composio" to 6_000_000L)))
            assertTrue(second.settle(ticket, mapOf("deepseek" to 9_000_000L, "composio" to 2_000_000L)))
            assertFalse(first.settle(ticket, mapOf("deepseek" to 0L, "composio" to 0L)))
            assertEquals(mapOf("deepseek" to 9_000_000L, "composio" to 2_000_000L), first.snapshot().byProvider)
            assertNull(first.reserve(mapOf("deepseek" to 9_000_001L)))
            assertNotNull(first.reserve(mapOf("deepseek" to 9_000_000L)))
        } finally { root.deleteRecursively() }
    }

    @Test fun unknownActualLocksLiveAndCannotBecomeZeroOnRestart() {
        val root = Files.createTempDirectory("eagle-audit-budget-unknown").toFile()
        try {
            val file = root.resolve("ledger.json")
            val ledger = AuditSpendLedger(file)
            val ticket = requireNotNull(ledger.reserve(mapOf("deepseek" to 100L, "composio" to 700L)))
            assertTrue(ledger.settle(ticket, mapOf("deepseek" to 25L, "composio" to null)))
            val resumed = AuditSpendLedger(file)
            assertEquals(mapOf("deepseek" to 25L), resumed.snapshot().byProvider)
            assertTrue(resumed.snapshot().unknownCost)
            assertNull(resumed.reserve(mapOf("deepseek" to 1L)))
        } finally { root.deleteRecursively() }
    }

    @Test fun damagedLedgerIsNotAnEmptyBudget() {
        val root = Files.createTempDirectory("eagle-audit-budget-damaged").toFile()
        try {
            val file = root.resolve("ledger.json").apply { writeText("{\"spent\":false}") }
            val error = runCatching { AuditSpendLedger(file).reserve(mapOf("deepseek" to 1L)) }.exceptionOrNull()
            assertTrue(error is java.io.IOException)
        } finally { root.deleteRecursively() }
    }
}
