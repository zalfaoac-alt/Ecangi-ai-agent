package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SovereignGateTest {

    private class FakeApproval(var approve: Boolean) : SovereignGate.ApprovalHandler {
        var lastReason: String = ""
        override suspend fun requestApproval(reason: String): Boolean {
            lastReason = reason
            return approve
        }
    }

    @Test
    fun readToolIsAllowed() = runBlocking {
        val gate = SovereignGate(FakeApproval(false))
        assertTrue(gate.decide("read_saved_file") is SovereignGate.Decision.Allow)
    }

    @Test
    fun webSearchIsAllowed() = runBlocking {
        val gate = SovereignGate(FakeApproval(false))
        assertTrue(gate.decide("web_search") is SovereignGate.Decision.Allow)
    }

    @Test
    fun createFileIsAllowed() = runBlocking {
        val gate = SovereignGate(FakeApproval(false))
        assertTrue(gate.decide("save_to_file") is SovereignGate.Decision.Allow)
    }

    @Test
    fun overwriteRequiresApproval() = runBlocking {
        val gate = SovereignGate(FakeApproval(false))
        assertTrue(gate.decide("overwrite_file") is SovereignGate.Decision.RequireApproval)
    }

    @Test
    fun deleteRequiresApproval() = runBlocking {
        val gate = SovereignGate(FakeApproval(false))
        assertTrue(gate.decide("delete_file") is SovereignGate.Decision.RequireApproval)
    }

    @Test
    fun moneyRequiresApproval() = runBlocking {
        val gate = SovereignGate(FakeApproval(false))
        assertTrue(gate.decide("send_payment") is SovereignGate.Decision.RequireApproval)
    }

    @Test
    fun publishRequiresApproval() = runBlocking {
        val gate = SovereignGate(FakeApproval(false))
        assertTrue(gate.decide("publish") is SovereignGate.Decision.RequireApproval)
    }

    @Test
    fun unknownToolRequiresApproval() = runBlocking {
        val gate = SovereignGate(FakeApproval(false))
        assertTrue(gate.decide("mystery_tool") is SovereignGate.Decision.RequireApproval)
    }

    @Test
    fun approvedActionExecutes() = runBlocking {
        val gate = SovereignGate(FakeApproval(true))
        var executed = false
        val result = gate.executeIfApproved("send_payment") { executed = true }
        assertTrue(result)
        assertTrue(executed)
    }

    @Test
    fun deniedActionDoesNotExecute() = runBlocking {
        val gate = SovereignGate(FakeApproval(false))
        var executed = false
        val result = gate.executeIfApproved("send_payment") { executed = true }
        assertFalse(result)
        assertFalse(executed)
    }
}
