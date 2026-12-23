package org.ecangi.agent.iaaa.provider

import org.ecangi.agent.iaaa.ProviderFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FreeProviderRuntimeTest {
    @Test fun qualificationAndRuntimeAdmissionRequireTheSameZeroPriceContract() {
        for (slot in FreeProviderSlot.entries) {
            val model = if (slot == FreeProviderSlot.OPEN_ROUTER) "v/m:free" else slot.defaultModel.ifBlank { "m" }
            val draft = checkNotNull(FreeProviderProfile.draft(slot, "a".repeat(32), model, "dummy", true))
            assertEquals(slot == FreeProviderSlot.OPEN_ROUTER, FreeProviderRuntime.supportsFreeRequest(draft))
            assertEquals(slot == FreeProviderSlot.OPEN_ROUTER,
                FreeProviderRuntime.supportsFreeRequest(draft.examined(ModelExam.Result.PASSED)))
        }
    }

    @Test fun reportedChargeStopsNextRequestBeforeExistingMeterAdmission() {
        var calls = 0
        var reported = 0L
        val counted = object : ModelMeter {
            override fun before() { calls++ }
            override fun after(micros: Long?) { reported += micros ?: 0 }
        }
        val meter = FreeProviderRuntime.freeMeter(counted, { reported > 0 }, { "blocked" })
        meter.before()
        meter.after(0L)
        meter.before()
        assertEquals(2, calls)
        meter.after(1L)
        val result = runCatching { meter.before() }
        assertTrue(result.exceptionOrNull() is ProviderFailure.Unavailable)
        assertFalse(result.isSuccess)
        assertEquals(2, calls)
    }
}
