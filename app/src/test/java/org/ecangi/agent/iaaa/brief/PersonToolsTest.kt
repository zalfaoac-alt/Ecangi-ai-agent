package org.ecangi.agent.iaaa.brief

import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PersonToolsTest {
    @get:Rule val temp = TemporaryFolder()
    private val pages by lazy { PersonPages(File(temp.root, PersonPages.FILE_NAME)) }
    private fun run(name: String, arguments: JSONObject) = runBlocking {
        JSONObject(PersonTools({ pages }, { 5 }).all.first { it.definition.name == name }.execute(arguments))
    }

    @Test fun onePersonWithTwoSpellingsHasOnePage() {
        run(PersonTools.WRITE, JSONObject().put("name", "Karim Haddad").put(
            "other_names", JSONArray(listOf("كريم حداد"))).put("page", "first"))
        run(PersonTools.WRITE, JSONObject().put("name", "كريم  حداد ").put("page", "second"))
        assertEquals("second", run(PersonTools.READ, JSONObject().put("name", "karim haddad")).getString("page"))
        assertEquals("""["Karim Haddad"]""", run(PersonTools.READ, JSONObject()).getJSONArray("names").toString())
        assertFalse(run(PersonTools.READ, JSONObject().put("name", "Karim")).getBoolean("found"))
    }

    @Test fun aSecretIsNotKeptOnAPage() {
        run(PersonTools.WRITE, JSONObject().put("name", "A").put("page", "his password is Zx9!kkQ2"))
        assertFalse("Zx9!kkQ2" in pages.all().single().page)
    }

    /** Dot D6-07. */
    @Test fun twoPeopleOfOneNameKeepTheirOwnPagesAndTheEarlierPageIsNotLost() {
        fun write(name: String, page: String) = run(PersonTools.WRITE,
            JSONObject().put("name", name).put("other_names", JSONArray(listOf("Ahmad"))).put("page", page))
        write("Ahmad the plumber", "owes me a visit"); write("Ahmad the lawyer", "has my file")
        assertEquals(listOf("owes me a visit", "has my file"), pages.all().map { it.page })
        val read = run(PersonTools.READ, JSONObject().put("name", "ahmad"))
        assertEquals("""["Ahmad the lawyer"]""", read.getJSONArray("others_of_this_name").toString())
        assertTrue("whom he means" in read.getString("note"))
        assertEquals("has my file", write("Ahmad the lawyer", "gave it back").getString("before"))
        assertEquals("the same page again loses nothing", "has my file", write("Ahmad the lawyer", "gave it back")
            .getString("before"))
        assertEquals(pages.all(), PersonPages.decode(JSONArray(PersonPages.encode(pages.all()).toString())))
        assertFalse(run(PersonTools.READ, JSONObject().put("name", "Ahmad the plumber")).has("others_of_this_name"))
    }
}
