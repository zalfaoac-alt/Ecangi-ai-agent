package org.ecangi.agent.iaaa.metacog

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ModelPathsTest {
    @Test fun `reads the final object after free reasoning`() {
        val json = "{\"answer\": 42, \"assumptions\": [\"flat rate\", \"\"]}"
        val a = ModelPaths.parse("Set {x} first.\n```json\n$json\n```", "m")
        assertEquals(PathAnswer("42", "m", listOf("flat rate")), a)
    }

    @Test fun `anything else is no vote`() {
        listOf(null, "", "The answer is 42", "{\"answer\": \"yes\"}", "{\"answer\": null}", "{\"other\": 1}", "{broken",
            "{\"answer\": {\"value\": \"yes\"}}", "{\"answer\": [1]}",
            "{\"answer\": \"yes\", \"assumptions\": \"none\"}",
            "{\"answer\": \"yes\", \"assumptions\": [1]}")
            .forEach { assertNull("$it", ModelPaths.parse(it, "m")) }
        assertNull(ModelPaths.parse("{\"answer\": \"\", \"assumptions\": []}", "m"))
    }

    @Test fun `each path is a separate call without tools and without earlier answers`() = runBlocking {
        val sent = ArrayList<String>()
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                assertEquals(0, tools.length()); assertEquals("none", toolChoice)
                sent += messages.toString()
                return ModelTurn("{\"answer\":\"secret-${sent.size}\",\"assumptions\":[]}")
            }
        }
        val paths = ModelPaths(provider, "Q?", "deepseek")
        Strategy.entries.forEach { paths.run(it, 0) }
        assertEquals(Strategy.entries.size, sent.distinct().size)
        assertFalse(sent.any { "secret" in it })
    }

    @Test fun `nothing may follow the final object`() {
        val good = "{\"answer\": \"yes\", \"assumptions\": [\"a } in a text\"]}"
        assertEquals("yes", ModelPaths.parse("Because {this}. $good\n", "m")?.answer)
        listOf("$good Correction: no.", "$good}", "{\"result\": $good}", good.dropLast(1))
            .forEach { assertNull(it, ModelPaths.parse(it, "m")) }
        assertEquals("no", ModelPaths.parse(good + good.replace("yes", "no"), "m")?.answer)
    }

    @Test fun `finds where an object ends`() {
        assertEquals(1, ModelPaths.closing("{}", 0))
        assertEquals(7, ModelPaths.closing("{\"a\":{}} x", 0))
        assertEquals(6, ModelPaths.closing("{\"\\\"}\"}", 0))
        assertEquals(-1, ModelPaths.closing("{\"}\"", 0))
    }

    @Test fun strictTransportFormRejectsLenientJsonAndDuplicateKeys() {
        assertNull(ModelPaths.parse("{answer:'yes',assumptions:[]}", "fixture"))
        assertNull(ModelPaths.parse("""{"answer":"yes","answer":"no","assumptions":[]}""", "fixture"))
        assertEquals("yes", ModelPaths.parse("""{"answer":"yes","assumptions":[]}""", "fixture")?.answer)
    }

    @Test fun incompleteOrToolCallingTurnsAreNotFinishedReasoningVotes() = runBlocking {
        val content = """{"answer":"yes","assumptions":[]}"""
        val made = listOf(ModelTurn(content, finishReason = "length"),
            ModelTurn(content, listOf(org.ecangi.agent.iaaa.NativeToolCall("x", "unexpected", "{}"))))
        for (turn in made) {
            val source = object : LLMProvider {
                override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                    assertEquals(0, tools.length())
                    assertEquals("none", toolChoice)
                    return turn
                }
            }
            assertNull(ModelPaths(source, "question", "fixture").run(Strategy.DIRECT, 0))
            assertNull(ModelDeepPath(source, "fixture").answer("question"))
        }
    }

    @Test fun nativeReasoningAdaptersRespectTheExistingModelGate() = runBlocking {
        var calls = 0
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                calls++
                return ModelTurn("""{"answer":"yes","assumptions":[]}""")
            }
        }
        kotlinx.coroutines.withContext(org.ecangi.agent.iaaa.modules.WorkLease { false }) {
            listOf<suspend () -> Any?>(
                { ModelPaths(provider, "question", "family").run(Strategy.DIRECT, 0) },
                { ModelCausalReader(provider).read("question") },
                { ModelDeepPath(provider, "family").answer("question") }
            ).forEach { call ->
                org.junit.Assert.assertTrue(runCatching { call() }
                    .exceptionOrNull() is kotlinx.coroutines.CancellationException)
            }
        }
        assertEquals(0, calls)
    }
}
