package org.ecangi.agent.iaaa.composio

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppDirectoryTest {
    private fun row(slug: String, extra: String = "", meta: String = "\"description\":\"Pages\"") =
        """{"slug":"$slug","name":"${slug.uppercase()}","meta":{$meta}$extra}"""
    private fun read(vararg rows: String, total: Int = rows.size) =
        AppDirectory.read(JSONObject("""{"items":[${rows.joinToString()}],"total_items":$total}"""))!!

    @Test fun onlyHisSearchWordsAndTheListRulesAreSent() {
        val url = AppDirectory.address("  notion & more ")
        assertEquals("backend.composio.dev", url.host)
        assertEquals("notion & more", url.queryParameter("search"))
        assertEquals(setOf("limit", "sort_by", "managed_by", "search"), url.queryParameterNames)
        assertNull(AppDirectory.address("  ").queryParameter("search"))
    }

    @Test fun anAppIsReadyOnlyWhenTheProviderCanSignHimIn() {
        val (managed, own, free) = read(row("notion", ""","composio_managed_auth_schemes":["OAUTH2"]"""),
            row("zendesk", ""","composio_managed_auth_schemes":[]"""), row("weather", ""","no_auth":true""")).apps
        assertTrue(managed.ready); assertFalse(own.ready); assertTrue(free.ready && free.noSignIn)
    }

    @Test fun onlyAPlainHttpsPageIsOfferedAndInternalToolsAreNot() {
        fun page(url: String) = read(row("a", meta = "\"app_url\":\"$url\"")).apps.single().page
        assertEquals("https://notion.so/", page("https://notion.so"))
        for (bad in listOf("http://notion.so", "javascript:alert(1)", "https://u:p@evil.example", "x")) assertNull(
            bad, page(bad))
        assertTrue(read(row("composio_search"), row("bad slug")).apps.isEmpty())
    }

    @Test fun aListThatIsCutKnowsItAndAnotherAnswerIsNoList() {
        assertEquals(900, read(row("a"), total = 900).total)
        assertNull(AppDirectory.read(JSONObject("""{"error":"x"}""")))
    }

    @Test fun theListGoesOnToItsEnd() {
        val first = AppDirectory.read(JSONObject("""{"items":[${row("a")},${row("b")}],"total_items":3,"next_cursor":"abc"}"""))!!
        assertEquals("abc", AppDirectory.address("x", first.next).queryParameter("cursor"))
        val whole = first.with(read(row("b"), row("c"), total = 3))
        assertEquals(listOf("a", "b", "c"), whole.apps.map { it.slug })
        assertNull("the end", whole.next)
        assertNull(AppDirectory.address("x").queryParameter("cursor"))
    }

    /** Dot M17, M18, M20. */
    @Test fun theMostUsedComeFirstTwoOfOneNameStayTwoAndADescriptionIsWhole() {
        assertEquals("usage", AppDirectory.address("x").queryParameter("sort_by"))
        val same = AppDirectory.read(JSONObject("""{"items":[{"slug":"a","name":"Mail","meta":{}},{"slug":"b","name":"Mail","meta":{}}],"total_items":2}"""))!!
        assertEquals(listOf("a", "b"), same.apps.map { it.slug })
        val about = "w".repeat(AppDirectory.MOST_ABOUT)
        assertEquals(about, read(row("a", meta = "\"description\":\"$about\"")).apps.single().about)
    }

    /** Dot M16, M21. */
    @Test fun theWholeSearchIsSentAndAnAppWithoutANameIsShownByItsSlug() {
        val long = "w".repeat(200)
        assertEquals(long, AppDirectory.address(" ".repeat(90) + long).queryParameter("search"))
        assertEquals("notion", AppDirectory.read(JSONObject("""{"items":[{"slug":"notion","meta":{}}],"total_items":1}"""))!!.apps.single().name)
    }
}
