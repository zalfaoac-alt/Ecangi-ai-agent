package org.ecangi.agent.iaaa.mind

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.ChatTurn
import org.ecangi.agent.iaaa.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FromMemoryTest {
    private val invented = "The depot is at 12 Harbour Road, Tyre."
    private fun facts(vararg s: String, done: List<String> = emptyList()) = JSONObject().put(
        "facts", JSONArray(s.toList())).put("done", JSONArray(done)).toString()
    private fun tool(name: String, reply: String) = object : NativeTool {
        override val definition = ToolDefinition(name, name, JSONObject("""{"type":"object","properties":{}}"""))
        override suspend fun execute(arguments: JSONObject) = reply
    }

    /**
     * The mind invents an address and never notes it; the separate reading sends it to the web, and he gets what the
     * page says.
     */
    private fun run(question: String, check: String, second: ModelTurn, web: Boolean = true): Pair<String,
        List<String>> = runBlocking {
        val sent = mutableListOf<String>()
        var answers = 0
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                val last = messages.getJSONObject(messages.length() - 1).optString("content")
                val first = messages.getJSONObject(0).getString("content")
                val aside = when {
                    "statements that nobody can check" in first -> check
                    "limits HOW the assistant may work" in first -> """{"limits":[]}"""
                    tools.length() == 0 -> "{}"
                    else -> null
                }
                if (aside != null) return ModelTurn(aside, finishReason = "stop")
                sent += last
                return if (answers++ == 0) ModelTurn(invented, finishReason = "stop") else second
            }
        }
        val tools = listOf(tool("clock", "{}")) + if (web) listOf(tool("read_web_page", "{}")) else emptyList()
        val a = NativeToolOrchestrator(provider, tools, tools.associate {
            it.definition.name to ToolPermission.READ_ONLY },
            reviewer = ChatTurn.reviewerFor(provider, question), preferOriginal = ChatTurn::preferOriginal).run(
                question, envelopeMode = true)
        JSONObject(a.text).getString("answer") to sent
    }

    @Test fun anInventedFactGoesBackOnceAndWhatReplacesItIsKept() {
        val (answer, sent) = run("Where is the depot?", facts(invented), ModelTurn("Which depot do you mean?",
            finishReason = "stop"))
        assertEquals("Which depot do you mean?", answer)
        assertEquals(2, sent.size)
        assertTrue(sent[1], invented in sent[1] && "read the pages" in sent[1])
    }

    @Test fun aCleanOrUnreadableCheckAndAClosedWebChangeNothing() {
        val other = ModelTurn("another", finishReason = "stop")
        listOf(facts(), "no idea", facts("A sentence that is not in the answer.")).forEach {
            assertEquals(it, invented to 1, run("q", it, other).let { r -> r.first to r.second.size }) }
        assertEquals("where the web is not offered", 1, run("q", facts(invented), other, web = false).second.size)
    }

    @Test fun whereHeClosedTheWebOrAPageWasReadNothingIsAsked() = runBlocking {
        val page = ToolExecutionRecord("1", "read_web_page", true, """{"success":true,"text":"The depot is in Tyre."}""")
        val open = OwnerRequest(listOf("use only this text"))
        withContext(CompletionJudge.Best(true) + open) {
            assertTrue(FromMemory.applies(emptyList())); assertFalse(FromMemory.applies(listOf(page)))
            open.limit(OwnerRequest.Limit.GIVEN_ONLY, "only this text")
            assertFalse(FromMemory.applies(emptyList()))
        }
        assertFalse("outside a turn of his", FromMemory.applies(emptyList()))
    }

    /** "I exported it" with no tool behind it is not so; after a tool ran, the other check compares the two. */
    @Test fun aDeedWithoutAToolAndAnIgnoranceWithoutALookAreNamed() {
        val said = "I exported the file. I do not know your dog's name."
        val both = JSONObject(facts(done = listOf("I exported the file."))).put(
            "unsought", JSONArray().put("I do not know your dog's name.")).toString()
        val clock = ToolExecutionRecord("1", "clock", true, """{"time":"Tyre"}"""); val recall = clock.copy(name = "recall")
        assertEquals(FromMemory.Found(emptyList(), listOf("I exported the file."),
            listOf("I do not know your dog's name.")), FromMemory.parse(both, said, emptyList()))
        assertEquals(listOf("I do not know your dog's name."),
            FromMemory.parse(both, said, listOf(clock))!!.run { done + unsought })
        assertTrue("he was looked up, a tool ran", FromMemory.parse(both, said, listOf(recall))!!.none)
        assertNull(FromMemory.parse("""{"done":[]}""", said, emptyList()))
        fun asked(r: ToolExecutionRecord) = FromMemory.prompt(listOf("where?"), said, listOf(r)).getJSONObject(1)
            .getString("content")
        assertTrue(asked(clock).let { "WHAT THE TOOLS RETURNED" in it && "Tyre" in it && "done: each" !in it &&
            "unsought: each" in it })
        assertFalse("unsought: each" in asked(recall))
    }

    /**
     * GPT P4-05, second trial: two notes were "summed up" with their addresses and neither was opened. The record
     * knows that without a model.
     */
    @Test fun anAddressNoToolGaveIsOpenedFirst() = runBlocking {
        val said = "First note (https://a.example/page): the climate. See **https://b.example/x/**, and " +
            "`https://code.example` as an example."
        val search = ToolExecutionRecord("1", "web_search", true, """{"results":[{"url":"https:\/\/b.example\/x"}]}""")
        assertEquals(listOf("https://a.example/page", "https://b.example/x/"), FromMemory.unopened(said, emptyList()))
        assertEquals(listOf("https://a.example/page"), FromMemory.unopened(said, listOf(search)))
        val mind = object : LLMProvider { override suspend fun complete(messages: JSONArray, tools: JSONArray,
            toolChoice: String) = ModelTurn(facts(), finishReason = "stop") }
        assertTrue(FromMemory.request(mind, listOf("sum them up"), said, emptyList())!!.contains(
            "no tool gave it: https://a.example/page."))
        assertNull(FromMemory.request(mind, listOf("q"), "No address here.", emptyList()))
    }

    /** Free, 2 Jan 2027: "Keep the internet out of this one" was answered with a search this check had asked for. */
    @Test fun whereHeWantsNoInternetNothingIsSentToSearchAndTheCodeKeepsIt() = runBlocking {
        val said = "Inflation was 9 % in 2022. I saved it for you."
        fun mind(quote: String, sure: Boolean = true) = object : LLMProvider { override suspend fun complete(
            messages: JSONArray, tools: JSONArray, toolChoice: String) = ModelTurn(if ("no_internet" in
            messages.toString()) """{"no_internet":$sure}""" else JSONObject().put("facts",
            JSONArray().put("Inflation was 9 % in 2022.")).put("done", JSONArray().put("I saved it for you."))
            .put("unsought", JSONArray()).put("offline", quote).toString(), finishReason = "stop") }
        val his = listOf("Go online for the price.", "Keep the internet out of this one: what is inflation?")
        val request = OwnerRequest(his)
        withContext(request) {
            val searched = FromMemory.request(mind("Go online"), his, said, emptyList())!!
            assertTrue("words of an earlier message close nothing", "Search for these facts now" in searched)
            assertTrue("one reading alone closes nothing", "Search for these facts now" in FromMemory.request(
                mind("Keep the internet out of this one", false), his, said, emptyList())!!)
            assertNull(request.refusal("web_search"))
            val back = FromMemory.request(mind("Keep the internet out of this one"), his, said, emptyList())!!
            assertFalse(back, "9 %" in back || "Search for these facts" in back)
            assertTrue(back, "I saved it for you." in back && "open nothing" in back)
        }
        assertEquals(OwnerRequest.OUTSIDE_CODE, request.refusal("web_search"))
    }
}
