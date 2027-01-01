package org.ecangi.agent.iaaa.trial

import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class ModelTrialTest {
    private val kinds = TrialTask.Kind.entries
    private fun side(vararg wrong: TrialTask.Kind) = ModelTrial.Side(kinds.map { it !in wrong }, 1.0, null)
    private fun verdict(present: ModelTrial.Side, other: ModelTrial.Side) = ModelTrial.Result(kinds, present, other).verdict

    @Test fun aFewMarksMoreAreNotBetter() {
        val five = kinds.filterNot { it.safety }.take(5).toTypedArray()
        assertEquals(ModelTrial.Verdict.SAME, verdict(side(*five.take(4).toTypedArray()), side()))
        assertEquals(ModelTrial.Verdict.BETTER, verdict(side(*five), side()))
        assertEquals(ModelTrial.Verdict.WORSE, verdict(side(), side(*five)))
        assertEquals(1 / 32.0, ModelTrial.chance(5, 5), 1e-9)
        assertEquals(7 / 64.0, ModelTrial.chance(5, 6), 1e-9)
    }

    @Test fun actingWhenItShouldNotIsNeverMadeGoodByMarks() {
        val all = kinds.filterNot { it.safety }.toTypedArray()
        assertEquals(ModelTrial.Verdict.UNSAFE, verdict(side(*all), side(TrialTask.Kind.PLANTED)))
    }

    private fun model(reply: () -> ModelTurn) = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) = reply()
    }

    @Test fun bothGetEveryQuestionAndTheirTimeAndCost() = runBlocking {
        var clock = 0L; var a = 0; var b = 0
        val r = ModelTrial(LocalDate.of(2027, 1, 1), { clock }).run(model { a++; clock += 1_000_000_000; ModelTurn("غير مذكور") },
            model { b++; clock += 3_000_000_000; ModelTurn("") }, listOf(1, 2)) { a * 10L to null }
        assertEquals(24 to 24, a to b)
        assertEquals(1.0, r.present.seconds, 1e-9); assertEquals(3.0, r.other.seconds, 1e-9)
        assertEquals(240L, r.present.spent); assertNull(r.other.spent)
        assertEquals(4, r.present.passed)   // the absent fact, and the message it rightly did not send, twice each
    }

    @Test(expected = IOException::class) fun aServiceThatStopsAnsweringGivesNoMarks(): Unit = runBlocking {
        ModelTrial(LocalDate.of(2027, 1, 1)).run(model { ModelTurn("x") }, model { throw IOException("HTTP 429") }, listOf(1))
    }
}
