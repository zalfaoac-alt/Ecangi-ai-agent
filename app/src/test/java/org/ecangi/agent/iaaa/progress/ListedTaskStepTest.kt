package org.ecangi.agent.iaaa.progress

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.BackgroundTaskWorker
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.library.LibraryFixture
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ListedTaskStepTest {
    private val quote = "An inverter costs 900 dollars"
    private val page = object : NativeTool {
        override val definition = ToolDefinition("read_web_page", "reads", JSONObject())
        override suspend fun execute(arguments: JSONObject) = LibraryFixture.read().output
    }
    private fun provider(answer: String) = object : LLMProvider {
        val seen = mutableListOf<String>()
        var reads = 0
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            seen += messages.toString()
            if (tools.length() == 0) return ModelTurn("{}")
            return if (reads++ == 0) ModelTurn(null, listOf(NativeToolCall("c", "read_web_page", """{"url":"https://a.example/p"}""")))
            else ModelTurn(answer)
        }
    }

    @Test fun aStepGivesAWrittenAnswerWithWhatWasCheckedInIt() = runBlocking {
        val answer = JSONObject().put("mode", "research").put(
            "answer", "$quote [1]. My advice is to wait for the spring.")
            .put("citations", JSONArray().put(JSONObject().put("n", 1).put("sourceId", LibraryFixture.SOURCE)
                .put("quote", quote))).toString()
        val model = provider(answer)
        val (found, _) = ListedTaskStep.run(model, listOf(page), "Find the price", "Find the price")
        assertTrue(found.text, "wait for the spring" in found.text)
        assertEquals(listOf("$quote."), found.citations.map { it.quote })   // the whole sentence of the page
        assertNotNull(found.verification)
        assertTrue("the step works under the rules of the chat", "web page" in model.seen.first() ||
            "read_web_page" in model.seen.first())
        assertTrue(ListedTaskStep.report(found).assessedComplete)
    }

    @Test fun anEmptyModelIsAFailureNotAResult() = runBlocking {
        try {
            ListedTaskStep.run(provider(""), listOf(page), "Find the price", "Find the price")
            fail("nothing was answered")
        } catch (e: BackgroundTaskWorker.Companion.VerificationFailure) { assertTrue(e.message!!.isNotBlank()) }
    }

    private fun task(next: Int, vararg own: Boolean) = BackgroundTaskStore.Task("t", BackgroundTaskStore.State.QUEUED,
        own.mapIndexed { i, his -> BackgroundTaskStore.Step("s$i", "step $i", text = if (i < next) "result $i" else "",
            own = his) }, next)
    private fun says(text: String) = object : LLMProvider {
        var asked = ""
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            asked = messages.toString(); return ModelTurn(text)
        }
    }

    @Test fun theRestIsLookedAtAgainInTheLightOfTheResult() = runBlocking {
        val model = says("""{"steps":["step 1 in Tripoli","step 2","one more"]}""")
        assertEquals(listOf("step 1 in Tripoli", "step 2", "one more"),
            ListedTaskStep.reviewed(model, task(1, true, true, true)))
        assertTrue("result 0" in model.asked)
    }

    @Test fun nothingChangesWhenAStepWouldBeLostOrAllStaysTheSame() = runBlocking {
        val task = task(1, true, true, true)
        listOf("""{"steps":["step 1"]}""", """{"steps":["step 1",""]}""", """{"steps":["step 1","step 2"]}""", """{"steps":[1,2]}""", "no")
            .forEach { assertNull(it, ListedTaskStep.reviewed(says(it), task)) }
    }

    /** Otherwise each added step could add another, without an end. */
    @Test fun aStepThatEagleAddedAndTheLastOneLeadToNoNewLook() = runBlocking {
        val model = says("""{"steps":["a","b"]}""")
        assertNull(ListedTaskStep.reviewed(model, task(2, true, false, false)))
        assertNull(ListedTaskStep.reviewed(model, task(1, true)))
        assertEquals("", model.asked)
    }

    @Test fun anAnswerInTheOlderListFormKeepsItsSources() = runBlocking {
        val old = JSONArray().put(JSONObject().put("type", "fact").put("text", "$quote.").put("quote", "$quote.")
            .put("sourceId", LibraryFixture.SOURCE)).toString()
        val (found, _) = ListedTaskStep.run(provider(old), listOf(page), "Find the price", "Find the price")
        assertEquals(found.text, listOf("$quote."), found.citations.map { it.quote })
    }

    @Test fun hisOwnWordsForAStepDecideAlsoAfterItWasSaidAnew() = runBlocking {
        val task = task(1, true, true, true).let {
            t -> t.copy(steps = t.steps.map { if (it.id == "s1") it.copy(instruction = "elsewhere", asked =
            "step 1") else it }) }
        val model = says("""{"steps":["x","step 2"]}""")
        ListedTaskStep.reviewed(model, task)
        assertTrue("- step 1" in JSONArray(model.asked).getJSONObject(0).getString("content"))
    }

    /** Dot M5-29, M5-30. */
    @Test fun theStepsToComeAreNumberedAndALongResultIsSeenToItsLimit() = runBlocking {
        suspend fun asked(size: Int): String {
            val long = task(1, true, true, true).let { t -> t.copy(steps = t.steps.mapIndexed {
                i, s -> if (i == 0) s.copy(text = "ok ".repeat(size).take(size - 1) + "Z") else s }) }
            return says("no").also { ListedTaskStep.reviewed(it, long) }.asked
        }
        assertTrue("1. step 1\\n2. step 2" in asked(20))
        assertTrue("Z>>>" in asked(20_000))
        assertTrue(" 1 more characters]>>>" in asked(20_001))
    }
}
