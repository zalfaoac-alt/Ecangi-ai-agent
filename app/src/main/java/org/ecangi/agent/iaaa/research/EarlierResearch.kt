package org.ecangi.agent.iaaa.research

import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.deepmemory.BackupSecretValues
import org.ecangi.agent.iaaa.diag.Stamp
import org.ecangi.agent.iaaa.library.LibraryKeeper
import org.ecangi.agent.iaaa.library.LibraryRow
import org.ecangi.agent.iaaa.library.ResearchLibrary
import org.json.JSONArray
import org.json.JSONObject

/**
 * What Eagle already found on a question, looked at before the web: what it said and when, and the pages it stood on.
 * It is a place to begin and something to compare with, never a source: a fact is used only after its page is read
 * again. A research that was written beside his own remembered facts stays out, because these words go to the web.
 */
internal object EarlierResearch {
    /** So many are told with what they said; of the others that bear on it, the question, the date and the pages. */
    private const val NAMED = 3
    private const val LOOKED_AT = 12
    private const val WORDS = 4_000

    fun of(library: ResearchLibrary, question: String, project: String?): String = runCatching {
        LibraryKeeper.near(library.find(question, LOOKED_AT, project), question).filterNot { it.personal }
            .mapIndexedNotNull { i, row ->
            library.item(row.id)?.let { item -> words(row, if (i < NAMED) item.report else "", item.facts.map {
                it.url }) }
                ?.also { if (i < NAMED) library.used(row.id) }
        }.joinToString("\n\n")
    }.getOrDefault("")

    private fun words(row: LibraryRow, report: String, urls: List<String>) =
        "Researched " + Stamp.full(row.at) + ": " + clean(row.question) + said(clean(report)) +
            "\nIt stood on: " + urls.distinct().joinToString(", ")

    /** In a chat the library is one of the tools; a phone without it simply begins on the web. */
    suspend fun of(tool: NativeTool?, question: String): String {
        if (tool == null) return ""
        return try {
            val rows = JSONObject(tool.execute(JSONObject().put("query", question))).optJSONArray("researches")
                ?: JSONArray()
            (0 until rows.length()).mapNotNull { opened(tool, rows.getJSONObject(it).getString("id"), it < NAMED) }
                .joinToString("\n\n")
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { "" }
    }

    private suspend fun opened(tool: NativeTool, id: String, whole: Boolean): String? {
        val item = JSONObject(tool.execute(JSONObject().put("id", id)))
        if (item.optBoolean("personal", true)) return null
        val quotes = item.optJSONArray("quotes")
        val urls = (0 until (quotes?.length() ?: 0)).mapNotNull { quotes?.optJSONObject(it)?.optString("url") }
        return "Researched " + item.optString("researched") + ": " + item.optString("question") +
            said(if (whole) item.optString("report") else "") + "\nIt stood on: " + urls.distinct().joinToString(", ")
    }

    /** A report that is longer than what is told of it says so. */
    private fun said(report: String) = if (report.isEmpty()) "" else
        "\nIt said: " + report.take(WORDS) + if (report.length > WORDS) " [… the rest is in the library]" else ""

    private fun clean(text: String) = BackupSecretValues.text(text)
}
