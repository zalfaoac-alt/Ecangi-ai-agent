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
}
