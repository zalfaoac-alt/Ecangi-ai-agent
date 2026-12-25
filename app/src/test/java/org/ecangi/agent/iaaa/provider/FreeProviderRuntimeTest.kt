package org.ecangi.agent.iaaa.provider

import org.ecangi.agent.iaaa.ProviderFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import android.content.SharedPreferences
import java.lang.reflect.Proxy
import kotlinx.coroutines.async

class FreeProviderRuntimeTest {
    @Test fun disableReenableAndPaidRevocationInvalidateAnEarlierGeneration() {
        val values = mutableMapOf<String, Any?>()
        val prefs = Proxy.newProxyInstance(SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class
            .java)) { _, method, args ->
            when (method.name) {
                "getLong", "getBoolean", "getString" -> values[args[0] as String] ?: args[1]
                "edit" -> Proxy.newProxyInstance(SharedPreferences.Editor::class.java.classLoader,
                    arrayOf(SharedPreferences.Editor::class.java)) { proxy, edit, x ->
                    when (edit.name) {
                        "putLong", "putString", "putBoolean" -> { values[x[0] as String] = x[1]; proxy }
                        "commit" -> true
                        else -> error(edit.name)
                    }
                }
                else -> error(method.name)
            }
        } as SharedPreferences
        val p = FreeProviderPolicy(prefs) { "exact-paid-identity" }
        p.enable(true)
        val first = p.generation
        p.enable(false); p.enable(true)
        assertTrue(p.generation > first)
        val second = p.generation
        p.allowPaid(true); p.allowPaid(false); p.allowPaid(true)
        assertTrue(p.generation > second)
        assertTrue(p.paidAllowed)
    }

    @Test fun freeAdmissionsSerializeAcrossTwoMetersBeforeAChargeCanBeReused() = kotlinx.coroutines.runBlocking {
        val gate = kotlinx.coroutines.sync.Mutex()
        var recordedCost = 0L
        val counted = object : ModelMeter {
            override fun before() = Unit
            override fun after(micros: Long?) { recordedCost += micros ?: 0 }
        }
        val first = FreeProviderRuntime.freeMeter(counted, { recordedCost > 0 }, { "blocked" }, gate)
        val second = FreeProviderRuntime.freeMeter(counted, { recordedCost > 0 }, { "blocked" }, gate)
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        val a = async { first.admit { first.before(); entered.complete(Unit); release.await(); first.after(1) } }
        entered.await()
        val b = async { runCatching { second.admit { second.before(); second.after(0) } } }
        kotlinx.coroutines.yield()
        assertFalse(b.isCompleted)
        release.complete(Unit); a.await()
        assertTrue(b.await().exceptionOrNull() is ProviderFailure.Unavailable)
        assertEquals(1L, recordedCost)
    }
    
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
