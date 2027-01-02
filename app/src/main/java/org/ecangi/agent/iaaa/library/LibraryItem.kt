package org.ecangi.agent.iaaa.library

import org.ecangi.agent.iaaa.StrictJson
import org.json.JSONArray
import org.json.JSONObject

/** One quote a report rests on, with where and when it was read. */
internal data class LibraryFact(val quote: String, val sourceId: String, val url: String)

/** A page as it was read then. */
internal data class LibraryPage(val sourceId: String, val url: String, val text: String, val at: Long)

internal data class LibraryItem(
    val id: String, val at: Long, val question: String,
    /** Empty when the answer also held words of his mail or apps: then only the public pages are kept. */
    val report: String,
    val facts: List<LibraryFact> = emptyList(),
    /** Whether the work was judged to answer everything he asked. */
    val complete: Boolean = false,
    val project: String = "",
    /** The chat it was asked in: it goes with that chat when he deletes it for good. */
    val chat: String = "",
    /** His own remembered facts were read for it: what it says may hold them. */
    val personal: Boolean = false
)

/** What the index knows of one research. [part]: the backup file it belongs to, once it has one. */
internal data class LibraryRow(
    val id: String, val at: Long, val question: String, val words: String, val complete: Boolean, val project: String,
    val chat: String, val personal: Boolean, val chars: Int, val pageChars: Int, val usedAt: Long = 0, val uses: Int =
        0, val trashedAt: Long = 0, val part: Int = 0
) {
    val size: Long get() = chars.toLong() + pageChars
}

internal object LibraryCodec {
    fun item(i: LibraryItem): String = json(i).toString()

    fun json(i: LibraryItem): JSONObject = JSONObject().put("id", i.id).put("at", i.at).put("question", i.question)
        .put("report", i.report).put("complete", i.complete).put("project", i.project)
        .put("chat", i.chat).put("personal", i.personal)
        .put("facts", JSONArray(i.facts.map { JSONObject().put("quote", it.quote).put("sourceId", it.sourceId)
            .put("url", it.url) }))

    fun item(raw: String): LibraryItem = item(requireNotNull(StrictJson.objectOrNull(raw)) { "damaged library entry" })

    fun item(o: JSONObject) = LibraryItem(o.getString("id"), o.getLong("at"), o.getString("question"),
        o.getString("report"),
        each(o.getJSONArray("facts")) { LibraryFact(it.getString("quote"), it.getString("sourceId"), it.getString(
            "url")) },
        o.getBoolean("complete"), o.getString("project"), o.getString("chat"), o.getBoolean("personal"))

    fun pages(all: List<LibraryPage>): String = pagesJson(all).toString()

    fun pagesJson(all: List<LibraryPage>) = JSONArray(all.map { JSONObject().put("sourceId", it.sourceId)
        .put("url", it.url)
        .put("text", it.text).put("at", it.at) })

    fun pages(raw: String): List<LibraryPage> = pages(JSONArray(raw))

    fun pages(all: JSONArray): List<LibraryPage> =
        each(all) { LibraryPage(it.getString("sourceId"), it.getString("url"), it.getString("text"), it.getLong("at")) }

    fun pair(item: LibraryItem, pages: List<LibraryPage>): String =
        JSONObject().put("item", json(item)).put("pages", pagesJson(pages)).toString()

    fun pair(raw: String): Pair<LibraryItem, List<LibraryPage>> = JSONObject(raw)
        .let { item(it.getJSONObject("item")) to pages(it.getJSONArray("pages")) }
}

/** The list of the library, as it is written on the phone. */
internal object LibraryList {
    fun rows(rows: List<LibraryRow>): String = JSONArray(rows.map { r ->
        JSONObject().put("id", r.id).put("at", r.at).put("question", r.question).put("words", r.words)
            .put("complete", r.complete).put("project", r.project).put("chat", r.chat).put("personal", r.personal).put(
                "chars", r.chars).put("pageChars", r.pageChars)
            .put("usedAt", r.usedAt).put("uses", r.uses).put("trashedAt", r.trashedAt).put("part", r.part)
    }).toString()

    fun rows(raw: String): List<LibraryRow> = each(JSONArray(raw)) { o ->
        LibraryRow(o.getString("id"), o.getLong("at"), o.getString("question"), o.getString("words"),
            o.getBoolean("complete"),
            o.getString("project"), o.getString("chat"), o.getBoolean("personal"), o.getInt("chars"),
                o.getInt("pageChars"), o.getLong("usedAt"), o.getInt("uses"),
            o.getLong("trashedAt"), o.getInt("part"))
    }
}

private fun <T> each(all: JSONArray, read: (JSONObject) -> T): List<T> =
    (0 until all.length()).map { read(all.getJSONObject(it)) }
