package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.ask
import org.ecangi.agent.iaaa.overnight.OvernightAuthorization
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** His rule of 31 December 2026 in the night: told first, then a free service, else it stops and tells him. */
class BudgetHandoverTest {
    private val log = mutableListOf<String>()
    private var paid: () -> ModelTurn = { throw SpendMeter.BudgetReached(SpendMeter.DEEPSEEK, "limit") }
    private var free: () -> ModelTurn = { ModelTurn("free") }
    private var ready = true
    private var running = true
    private var freeOnly = false
    private var shown = true

    private fun service(name: String, answer: () -> ModelTurn) = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            log += name
            return answer()
        }
    }
    private val told = object : ServiceTold {
        override fun moving(cause: Throwable): Boolean = shown.also { log += "told: moving" }
        override fun untold(cause: Throwable): Throwable = cause.also { log += "waits untold" }
        override fun stopped(cause: Throwable, freeAsked: Boolean): Throwable = cause.also { log += "told: stopped" }
        override fun answered(name: String) { log += "told: $name" }
        override fun why(cause: Throwable, language: String) = ""
    }
    private fun step(route: Boolean = true) = BudgetHandover(service("paid") { paid() },
        if (!route) null else PaidFirstRoute({ true }, {
            listOf(FreeFirstRoute.Candidate("one", { ready }, service("free") { free() })) }, { "no free service" }),
        told, { freeOnly }) { if (!running) throw OvernightAuthorization.Refused(OvernightAuthorization.INACTIVE) }

    private fun ask(night: LLMProvider) = runBlocking {
        runCatching { night.ask(JSONArray().put(JSONObject().put("role", "user").put("content", "x"))).content }
            .getOrElse { it.javaClass.simpleName }
    }

    @Test fun insideHisBudgetThePaidServiceWorksAndNothingIsSaid() {
        paid = { ModelTurn("paid") }
        assertEquals("paid", ask(step()))
        assertEquals(listOf("paid"), log)
    }

    @Test fun heIsToldBeforeTheFreeServiceIsAskedAndItFinishesTheStep() {
        val night = step()
        assertEquals("free", ask(night))
        assertEquals("free", ask(night))
        assertEquals(listOf("paid", "told: moving", "free", "free"), log)
    }

    @Test fun whenHeWantsOnlyFreeServicesThePaidOneIsNotAsked() {
        freeOnly = true
        assertEquals("free", ask(step()))
        assertEquals(listOf("free"), log)
    }

    @Test fun withoutAFreeServiceItStopsAndTellsHim() {
        ready = false
        assertEquals("BudgetReached", ask(step()))
        assertEquals("BudgetReached", ask(step(route = false)))
        assertEquals(listOf("paid", "told: stopped", "paid", "told: stopped"), log)
        log.clear(); ready = true
        free = { throw IOException("HTTP 503") }
        assertEquals("BudgetReached", ask(step()))
        assertEquals(listOf("paid", "told: moving", "free", "told: stopped"), log)
    }

    @Test fun aFreeServiceThatFailsInTheMiddleOfTheWorkStopsItAndTellsHim() {
        for (failure in listOf("HTTP 503", "HTTP 429", "timeout")) {
            log.clear(); free = { ModelTurn("free") }
            val night = step()
            assertEquals("free", ask(night))
            free = { throw IOException(failure) }
            assertEquals(failure, "BudgetReached", ask(night))
            assertEquals(listOf("paid", "told: moving", "free", "free", "paid", "told: stopped"), log)
        }
    }

    @Test fun whenHisPhoneDoesNotShowTheNoticeTheWorkWaits() {
        shown = false
        assertEquals("BudgetReached", ask(step()))
        assertEquals(listOf("paid", "told: moving", "waits untold"), log)
    }

    @Test fun anotherFailureNeverMovesTheNightToAnotherServiceAndStopHoldsForTheFreeOneToo() {
        paid = { throw IOException("DeepSeek HTTP 503") }
        assertEquals("IOException", ask(step()))
        paid = { running = false; throw SpendMeter.BudgetReached(SpendMeter.DEEPSEEK, "limit") }
        assertEquals("Refused", ask(step()))
        assertTrue("free" !in log)
    }
}
