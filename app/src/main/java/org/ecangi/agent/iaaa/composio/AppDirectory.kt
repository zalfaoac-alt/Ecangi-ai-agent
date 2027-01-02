package org.ecangi.agent.iaaa.composio

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

/**
 * The apps Eagle can be connected to, as the provider lists them (GET /toolkits: search, sort_by, managed_by, limit).
 * Pure: the address asked and what is read from the answer. Only his own search words leave the phone.
 */
internal object AppDirectory {
    /** [ready]: he can connect it with one tap; otherwise the app first asks for keys of his own. */
    data class App(val slug: String, val name: String, val about: String, val page: String?, val noSignIn: Boolean,
        val ready: Boolean)

    /** [total]: how many apps match in all, so that a list that is cut says so. */
    data class Found(val apps: List<App>, val total: Int, /** Where the rest of the list begins; null at its end. */ val next: String? = null) {
        fun with(more: Found) = Found((apps + more.apps).distinctBy { it.slug }, maxOf(total, more.total), more.next)
    }

    const val SHOWN = 40
    internal const val MOST_ABOUT = 200
    private const val MOST_URL = 500
    private val toolkits = "https://backend.composio.dev/api/v3.1/toolkits".toHttpUrl()

    fun address(search: String, from: String? = null): HttpUrl = toolkits.newBuilder().apply {
        addQueryParameter("limit", "$SHOWN").addQueryParameter("sort_by", "usage").addQueryParameter(
            "managed_by", "all")
        search.trim().takeIf { it.isNotEmpty() }?.let { addQueryParameter("search", it) }
        from?.let { addQueryParameter("cursor", it) }
    }.build()

    /** null = not a list of apps, so nothing is claimed about what exists. */
    fun read(answer: JSONObject): Found? {
        val rows = answer.optJSONArray("items") ?: return null
        val apps = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }.mapNotNull(::app).distinctBy {
            it.slug }
        return Found(apps, maxOf(answer.optInt("total_items"), apps.size), (answer.opt("next_cursor") as? String)
            ?.takeIf { it.isNotBlank() })
    }

    private fun app(row: JSONObject): App? {
        val slug = (row.opt("slug") as? String)?.takeIf { ComposioClient.id(it) && ComposioOffers.isPublic(it) } ?:
            return null
        val meta = row.optJSONObject("meta")
        val free = row.opt("no_auth") == true
        return App(slug, line(row.opt("name"), slug), line(meta?.opt("description"), "").take(MOST_ABOUT),
            page(meta?.opt("app_url")), free, free || (row.optJSONArray("composio_managed_auth_schemes")?.length() ?:
                0) > 0)
    }

    private fun line(raw: Any?, otherwise: String): String = (raw as? String).orEmpty()
        .filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }.trim().ifEmpty {
            otherwise }

    /** Only a plain https address is offered as the app's own page. */
    private fun page(raw: Any?): String? = (raw as? String)?.takeIf { it.length <= MOST_URL }?.toHttpUrlOrNull()
        ?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() }?.toString()
}
