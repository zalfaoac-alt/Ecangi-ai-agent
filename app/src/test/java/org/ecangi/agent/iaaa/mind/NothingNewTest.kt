package org.ecangi.agent.iaaa.mind

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.ToolPermission
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NothingNewTest {
    private fun call(args: String = "{}", name: String = "t") = NativeToolCall("id", name, args)
    private fun done(output: String, success: Boolean = true) = ToolExecutionRecord("id", "t", success, output)

    @Test fun somethingNewStartsTheCountAgain() {
        val watch = NothingNew(2)
        watch.saw(call(), done("a"), true); assertFalse(watch.roundEnded())
        watch.saw(call("""{"q":2}"""), done("a"), true); assertFalse(watch.roundEnded())
        watch.saw(call(), done("b"), true); assertFalse(watch.roundEnded())
        watch.saw(call(), done("x", success = false), true); assertFalse(watch.roundEnded())
        watch.saw(call(), done("b"), true); assertTrue(watch.roundEnded())
    }

    @Test fun differentActionsWithTheSameReceiptAreProgress() {
        val watch = NothingNew(1)
        for (i in 1..5) { watch.saw(call("""{"item":$i}"""), done("saved"), false); assertFalse(watch.roundEnded()) }
        watch.saw(call("""{"item":5}"""), done("saved"), false); assertTrue(watch.roundEnded())
    }

    /** A mind that needs [useful] steps and then answers, or one that repeats itself for ever. */
    private class Mind(private val useful: Int) : LLMProvider {
        var turns = 0
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            turns++
            if (toolChoice == "none" || turns > useful && useful > 0) return ModelTurn("done")
            return ModelTurn(null, listOf(NativeToolCall("c$turns", "look", JSONObject().put("step", turns)
                .toString())))
        }
    }
    private fun looker(answer: (Int) -> String) = object : NativeTool {
        override val definition = ToolDefinition("look", "look", JSONObject())
        override suspend fun execute(arguments: JSONObject) = answer(arguments.getInt("step"))
    }
    private fun run(mind: Mind, answer: (Int) -> String) = runBlocking {
        NativeToolOrchestrator(mind, listOf(looker(answer)), mapOf("look" to ToolPermission.READ_ONLY)).run("go") }

    /** The old caps were 12 rounds and 48 calls. */
    @Test fun longUsefulWorkIsNotCutByANumber() {
        val result = run(Mind(75)) { """{"success":true,"page":$it}""" }
        assertEquals("done", result.text)
        assertEquals(75, result.toolResults.size)
    }

    @Test fun workThatBringsNothingNewEndsWithAnAnswer() {
        val mind = Mind(0)
        val result = run(mind) { """{"success":true,"page":"the same"}""" }
        assertEquals("one useful round and ${NothingNew.PATIENCE} idle ones", 1 + NothingNew.PATIENCE,
            result.toolResults.size)
        assertEquals(mind.turns, result.modelRounds)
    }
}
