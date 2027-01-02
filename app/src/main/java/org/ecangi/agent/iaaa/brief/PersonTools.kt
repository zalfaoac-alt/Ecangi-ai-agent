package org.ecangi.agent.iaaa.brief

import android.content.Context
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.deepmemory.BackupSecretValues
import org.ecangi.agent.iaaa.diag.Stamp
import org.ecangi.agent.iaaa.screen.EnableService
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.json.JSONObject

/**
 * Reading and renewing the page of a person; gathering what goes on it is the work of the mind with its other tools.
 */
internal class PersonTools(private val pages: () -> PersonPages, private val now: () -> Long =
    System::currentTimeMillis) {
    constructor(context: Context) : this({ PersonPages.of(context) })

    private fun tool(name: String, description: String, schema: String, run: (JSONObject) -> JSONObject) =
        object : NativeTool {
        override val definition = ToolDefinition(name, description, JSONObject(schema))
        override suspend fun execute(arguments: JSONObject): String =
            if (ScreenPolicy.stopped.get()) ScreenPolicy.error("STOPPED_BY_OWNER", EnableService.STOPPED_NOTE) else
                run(arguments).toString()
    }

    val all: List<NativeTool> = listOf(
        tool(READ, "The page Eagle keeps about a person, company or office he deals with; without a name, all the " +
            "names. Read it first whenever he prepares to meet, " +
            "call or write to someone, then bring it up to date: his calendar, promises both ways, mails with them, what you remember, projects, and for public " +
            "figures and firms the web. Give him one page: who they are to him, where things stand, what each owes the other, what was last said and when, and " +
            "what he should raise now. Say where each thing comes from and what you could not see.",
            """{"type":"object","properties":{"name":{"type":"string"}}}""") { a ->
            val name = a.optString("name").trim()
            val store = pages()
            if (name.isEmpty()) JSONObject().put("names", JSONArray(store.all().map { it.name }))
            else store.find(name).let { all -> all.firstOrNull()?.let { first -> row(first).put("found", true).apply {
                if (all.size > 1) put("others_of_this_name", JSONArray(all.drop(1).map { it.name })).put(
                    "note", "Several people go by this name: be sure whom he means.")
            } } ?: JSONObject().put("found", false) }
        },
        tool(WRITE, "Keep or renew the page of a person, company or office, on this phone only. Write the whole " +
            "page anew with the dates of what it says; leave out " +
            "passwords, card numbers and codes. other_names: other spellings or languages of the name, so that one person never gets two pages. Two people of one name are two pages: put what tells them apart into the name. " +
            "The page before this one is kept and given back as before: what was true there and is missing now belongs on the new page.",
            """{"type":"object","properties":{"name":{"type":"string"},"other_names":{"type":"array","items":{"type":"string"}},"page":{"type":"string"}},"required":["name","page"]}""") { a ->
            val name = a.optString("name").trim()
            val text = BackupSecretValues.text(a.optString("page").trim())
            if (name.isEmpty() || text.isEmpty()) return@tool JSONObject(
                ScreenPolicy.error("INVALID_ARGUMENT", "name and page are needed"))
            val others = a.optJSONArray("other_names")?.let {
                o -> (0 until o.length()).map { o.optString(it).trim() }.filter(String::isNotEmpty) }.orEmpty()
            row(pages().keep(PersonPage(name, others, text, now()))).put("ok", true).put("operation", WRITE)
        })

    private fun row(p: PersonPage) = JSONObject().put("name", p.name).put("other_names", JSONArray(p.other)).put(
        "written", Stamp.full(p.at)).put("page", p.page)
        .apply { if (p.before.isNotEmpty()) put("before", p.before) }

    companion object {
        const val READ = "person_page"
        const val WRITE = "person_page_write"
    }
}
