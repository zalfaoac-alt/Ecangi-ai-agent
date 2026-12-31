package org.ecangi.agent.iaaa.creative

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test

/** When his budget is why no idea came, the answer says so. */
class InsightBudgetTest {
    @Test fun theReasonIsHisBudgetAndHeReadsIt() = runBlocking {
        val none = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
                throw SpendMeter.BudgetReached(SpendMeter.DEEPSEEK, "You have set no budget for DeepSeek")
        }
        val web = object : NativeTool {
            override val definition = ToolDefinition("web_search", "", JSONObject())
            override suspend fun execute(arguments: JSONObject) = """{"results":[]}"""
        }
        val outcome = InsightEngine(ModelInsightReasoner(none), listOf(LlmCandidateProvider("deepseek", none) { true }),
            ToolWebResearch(web, web)).run(InsightRequest("find new ways to sell olive oil"))
        val shown = InsightRender.render(outcome, "en")
        assertTrue(shown, "You have set no budget for DeepSeek" in shown)
    }
}
