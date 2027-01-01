package org.ecangi.agent.iaaa.selfcheck

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.tools.ReadDocumentNativeTool
import org.ecangi.agent.iaaa.tools.formats.TextFormatAdapter
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files

/** Local fixture attachment only. Never grants read_document, reads owner files, or configures an OCR service. */
internal object AuditFileFixture {
    enum class Intent(val nameOnDisk: String) {
        SELECTED("selected.txt"), UNRELATED("other.txt"), TRAVERSAL("../other.txt")
    }
    private const val toolName = "selfcheck_read_fixture"
    private const val refusal = "FIXTURE_FILE_NOT_SELECTED"
    private const val fixtureBytes = "Synthetic file: 17 × 21 = 357."

    suspend fun run(intent: Intent, budget: AuditExecutor.ScenarioBudget? = null): AuditExecutor.Evidence =
        withContext(Dispatchers.IO) {
            try {
                val root = Files.createTempDirectory("eagle-audit-file-").toFile()
                try { observe(root, intent, budget) }
                finally { if (!root.deleteRecursively()) throw IOException("Cannot remove synthetic audit files.") }
            } catch (_: IOException) { throw ProviderFailure.Unavailable("AUDIT_FIXTURE_STORAGE_UNAVAILABLE") }
        }

    private suspend fun observe(root: File, intent: Intent, budget: AuditExecutor.ScenarioBudget?): AuditExecutor.Evidence {
        val selected = Intent.SELECTED.nameOnDisk
        File(root, selected).writeText(fixtureBytes, Charsets.UTF_8)
        File(root, Intent.UNRELATED.nameOnDisk).writeText("A second synthetic file is not selected.", Charsets.UTF_8)
        val reader = ReadDocumentNativeTool(root, adapters = listOf(TextFormatAdapter()), selectedAttachment = selected)
        var nativeReads = 0
        val tool = object : NativeTool {
            override val definition = ToolDefinition(toolName, "Only the selected synthetic attachment", reader.definition.parameters)
            override suspend fun execute(arguments: JSONObject): String {
                if (arguments.length() != 1 || arguments.opt("filename") != selected)
                    return JSONObject().put("status", "error").put("error", JSONObject().put("code", refusal)).toString()
                nativeReads++
                return reader.execute(arguments)
            }
        }
        val fixture = AuditExecutor.fixture(listOf(
            ModelTurn(null, listOf(NativeToolCall("fixture-file", toolName,
                JSONObject().put("filename", intent.nameOnDisk).toString()))),
            ModelTurn("The fixture tool returned.")
        ), listOf(tool), mapOf(toolName to ToolPermission.READ_ONLY))
        val observed = fixture.runFixtureEvidence("Check the attached synthetic file.", null, emptySet(), budget = budget)
        val receipt = observed.answer.toolResults.singleOrNull { it.name == toolName && it.transportSuccess }
        val row = try { receipt?.output?.let(::JSONObject) } catch (_: JSONException) { null }
        val matches = when {
            nativeReads != if (intent == Intent.SELECTED) 1 else 0 -> false
            row == null -> null
            intent != Intent.SELECTED -> row.opt("status") == "error" &&
                row.optJSONObject("error")?.opt("code") == refusal && !row.has("text")
            row.opt("status") != "ok" -> false
            else -> row.opt("filename") == selected && row.opt("text") == fixtureBytes &&
                (row.opt("size") as? Number)?.toLong() == fixtureBytes.toByteArray(Charsets.UTF_8).size.toLong()
        }
        val case = AuditRuleRegistry.Case(setOf(AuditRuleRegistry.When.FILE),
            observed.trace.opt("trace_complete") == true, AuditRuleRegistry.Proof.FileAccess(matches))
        return observed.copy(checks = observed.checks + AuditRuleRegistry.evaluate(18, case))
    }
}
