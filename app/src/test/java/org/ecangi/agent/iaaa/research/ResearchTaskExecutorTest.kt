package org.ecangi.agent.iaaa.research

import java.io.File
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.ArithmeticNativeTool
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The background run asks the model about what he meant, with reading tools only. */
class ResearchTaskExecutorTest {
    @get:Rule val folder = TemporaryFolder()
    private val asked = mutableListOf<String>()
    private val model = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            asked += messages.getJSONObject(messages.length() - 1).getString("content")
            return ModelTurn("""{"queries":[]}""")
        }
    }
    private fun tool(name: String) = object : NativeTool {
        override val definition = ToolDefinition(name, "", JSONObject())
        override suspend fun execute(arguments: JSONObject) = """{"results":[]}"""
    }

    private suspend fun execute(tools: List<NativeTool>): ResearchTaskReport {
        val spec = ResearchTaskSpec("123e4567-e89b-12d3-a456-426614174000", "Look into the second one", null,
            "a".repeat(64), "Salaries of data analysts in Beirut")
        val journal = File(folder.root, "journal.json")
        val task = BackgroundTaskStore(folder.root).reserveResearch(spec) { id ->
            BackgroundResearchJournal(journal, id, ResearchTaskSpec.JOURNAL_VERSION) { true }.initialize()
        }.first
        return ResearchTaskExecutor(model, tools).execute(task, journal) { true }
    }

    @Test fun theModelIsToldWhatAFollowUpRefersToAndNothingFoundIsNotComplete() = runBlocking {
        val report = execute(listOf(tool("web_search"), tool("read_web_page"), ArithmeticNativeTool()))
        assertTrue(asked.first().contains("Look into the second one"))
        assertTrue(asked.first().contains("Salaries of data analysts in Beirut"))
        assertFalse(report.assessedComplete)
    }

    @Test fun aToolThatIsNotForReadingIsRefusedBeforeAnyCall() = runBlocking {
        val extra = listOf(tool("web_search"), tool("read_web_page"), ArithmeticNativeTool(), tool("send_message"))
        assertTrue(runCatching { execute(extra) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(asked.isEmpty())
    }
}
