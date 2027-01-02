package org.ecangi.agent.iaaa.brief

import android.content.Context
import java.io.File
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONArray
import org.json.JSONObject

/** One page for each person, company or office he deals with. Sealed on the phone; it goes nowhere by itself. */
data class PersonPage(val name: String, val other: List<String>, val page: String, val at: Long,
                      /** The page as it stood before the last change. */ val before: String = "")

internal class PersonPages(private val file: File) {
    fun all(): List<PersonPage> = synchronized(LOCK) { read() }

    /**
     * The page whose own name it is comes first; others that go by the same name follow, as two people may share one.
     */
    fun find(name: String): List<PersonPage> = all().filter { same(it, name) }.sortedBy {
        plain(it.name) != plain(name) }

    /**
     * One page for one name or another spelling of it; that two pages share a spelling does not make them one person.
     */
    fun keep(page: PersonPage): PersonPage = synchronized(LOCK) {
        val rows = read()
        val old = rows.firstOrNull { plain(it.name) == plain(page.name) } ?: rows.firstOrNull { same(it, page.name) }
            ?: rows.firstOrNull { row -> page.other.any { plain(it) == plain(row.name) } }
        val new = page.copy(name = old?.name ?: page.name, other = (old?.other.orEmpty() + page.other + page.name)
            .distinct() - (old?.name ?: page.name),
            before = old?.let { if (it.page == page.page) it.before else it.page }.orEmpty())
        write(if (old == null) rows + new else rows.map { if (it == old) new else it })
        new
    }

    fun remove(name: String): Boolean = synchronized(LOCK) {
        val rows = read()
        val left = rows.filterNot { same(it, name) }
        // Twice: the previous version kept beside the file still named it.
        if (left.size != rows.size) repeat(2) { write(left) }
        left.size != rows.size
    }

    fun mergeFrom(copy: List<PersonPage>): Int = synchronized(LOCK) {
        val rows = read()
        val missing = copy.filter { p -> rows.none { same(it, p.name) } }
        if (missing.isNotEmpty()) write(rows + missing)
        missing.size
    }

    private fun same(row: PersonPage, name: String) = (row.other + row.name).any { plain(it) == plain(name) }
    private fun plain(name: String) = name.trim().lowercase(java.util.Locale.ROOT).replace(Regex("\\s+"), " ")
    private fun read() = SecureJson.text(file)?.let { decode(JSONArray(it)) }.orEmpty()
    private fun write(rows: List<PersonPage>) = SecureJson.write(file, encode(rows).toString())

    companion object {
        const val FILE_NAME = "people.json"
        private val LOCK = Any()
        fun of(context: Context): PersonPages { DeviceKey.init(context)
            return PersonPages(File(context.filesDir, FILE_NAME)) }

        fun encode(all: List<PersonPage>) = JSONArray(all.map {
            JSONObject().put("name", it.name).put("other", JSONArray(it.other)).put("page", it.page).put("at", it.at)
                .apply { if (it.before.isNotEmpty()) put("before", it.before) } })

        fun decode(rows: JSONArray): List<PersonPage> = (0 until rows.length()).map { rows.getJSONObject(it) }.map {
            o ->
            PersonPage(o.getString("name"), o.getJSONArray("other")
                .let { a -> (0 until a.length()).map(a::getString) }, o.getString("page"), o.getLong("at"),
                o.optString("before"))
        }.also { all -> require(all.all { it.name.isNotBlank() }) { "invalid page of a person" } }
    }
}
