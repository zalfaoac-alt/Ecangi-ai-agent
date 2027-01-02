package org.ecangi.agent.iaaa.cite

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.GeminiFallbackProvider
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.provider.BackupRoute
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class JudgeRouteTest {
    private class Mind(private val says: String?) : LLMProvider {
        var asked = 0
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            asked++; return ModelTurn(says ?: throw java.io.IOException("HTTP 500"), finishReason = "stop")
        }
    }
    private fun chat(own: Mind, route: BackupRoute?) = GeminiFallbackProvider(
        own, { error("never") }, { true }, route, { true })
    private fun ask(p: LLMProvider) = runBlocking { JudgeRoute.ask(p, JSONArray()) }

    @Test fun aSecondServiceHeAllowedEverythingChecks() {
        val own = Mind("own"); val other = Mind("other"); val route = BackupRoute("B", true, other)
        assertEquals("other", ask(chat(own, route)))
        assertEquals(0, own.asked)
        assertFalse("checking is not taking over", route.engaged)
    }

    @Test fun oneThatMaySeeOnlyHisQuestionNeverDoes() {
        val own = Mind("own"); val other = Mind("other")
        assertEquals("own", ask(chat(own, BackupRoute("B", false, other))))
        assertEquals(0, other.asked)
    }

    @Test fun whenTheSecondFailsTheFirstChecksAndOtherwiseNobody() {
        assertEquals("own", ask(chat(Mind("own"), BackupRoute("B", true, Mind(null)))))
        assertEquals(null, ask(chat(Mind(null), BackupRoute("B", true, Mind(null)))))
        assertEquals("own", ask(chat(Mind("own"), null)))
    }

    @Test fun aWatchedProviderKeepsTheSameRule() {
        val own = Mind("own"); val inner = chat(own, null)
        val watched = object : WatchedProvider { override val watched = inner
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) = error(
                "the stand-ins must not be reached") }
        assertEquals("own", ask(watched))
    }
}
