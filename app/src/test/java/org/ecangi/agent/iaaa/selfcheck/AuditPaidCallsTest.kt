package org.ecangi.agent.iaaa.selfcheck

import java.nio.file.Files
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditPaidCallsTest {
    @Test fun providersShareOneReservationAndTheirAuthorizedCallsAreOneShot() {
        val dir = Files.createTempDirectory("eagle-audit-paid").toFile()
        try {
            val ledger = AuditSpendLedger(dir.resolve("ledger"))
            val estimate = AuditRunPolicy.Estimate(mapOf("deepseek" to 20L, "composio" to 30L), 2, "fixture")
            val plan = listOf(AuditPaidCalls.Allowance("deepseek", 20), AuditPaidCalls.Allowance("composio", 30))
            val paid = AuditPaidCalls.open(ledger, plan, estimate, estimate)
            assertEquals(50L, ledger.snapshot().heldMicros)
            val deep = paid.beforeDispatch("deepseek")
            assertTrue(runCatching { paid.beforeDispatch("deepseek") }.exceptionOrNull() is SpendMeter.BudgetReached)
            val apps = paid.beforeDispatch("composio")
            paid.afterDispatch(deep, 17)
            paid.afterDispatch(deep, 9)
            paid.afterDispatch(apps, 29)
            paid.finish()
            paid.finish()
            assertEquals(mapOf("deepseek" to 17L, "composio" to 29L), ledger.snapshot().byProvider)
            assertEquals(0L, ledger.snapshot().heldMicros)
            assertFalse(ledger.snapshot().unknownCost)
            assertTrue(runCatching { paid.beforeDispatch("composio") }.exceptionOrNull() is SpendMeter.BudgetReached)
        } finally { dir.deleteRecursively() }
    }

    @Test fun outstandingAttemptRemainsUnknownButPriorMeasuredCostsAreRetained() {
        val dir = Files.createTempDirectory("eagle-audit-unsettled").toFile()
        try {
            val ledger = AuditSpendLedger(dir.resolve("ledger"))
            val estimate = AuditRunPolicy.Estimate(mapOf("deepseek" to 40L), 2, "fixture")
            val plan = List(2) { AuditPaidCalls.Allowance("deepseek", 20) }
            val paid = AuditPaidCalls.open(ledger, plan, estimate, estimate)
            paid.afterDispatch(paid.beforeDispatch("deepseek"), 17)
            paid.beforeDispatch("deepseek")
            paid.finish()
            assertEquals(mapOf("deepseek" to 17L), ledger.snapshot().byProvider)
            assertTrue(ledger.snapshot().unknownCost)
        } finally { dir.deleteRecursively() }
    }
    @Test fun damagedLedgerAfterReservationIsAStopNotACallOrRetrySignal() {
        val dir = Files.createTempDirectory("eagle-audit-damaged").toFile()
        try {
            val file = dir.resolve("ledger")
            val ledger = AuditSpendLedger(file)
            val estimate = AuditRunPolicy.Estimate(mapOf("deepseek" to 20L), 1, "fixture")
            val plan = listOf(AuditPaidCalls.Allowance("deepseek", 20))
            val paid = AuditPaidCalls.open(ledger, plan, estimate, estimate)
            file.writeText("corrupt")
            val error = runCatching { paid.beforeDispatch("deepseek") }.exceptionOrNull()
            assertTrue(error is SpendMeter.BudgetReached)
            assertTrue(error is org.ecangi.agent.iaaa.ProviderFailure.Unavailable)
        } finally { dir.deleteRecursively() }
    }
}
