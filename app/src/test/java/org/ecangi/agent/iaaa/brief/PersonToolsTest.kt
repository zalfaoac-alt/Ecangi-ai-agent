package org.ecangi.agent.iaaa.brief

import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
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
        run(PersonTools.WRITE, JSONObject().put("name", "Karim Haddad").put("other_names", JSONArray(listOf("كريم حداد"))).put("page", "first"))
        run(PersonTools.WRITE, JSONObject().put("name", "كريم  حداد ").put("page", "second"))
        assertEquals("second", run(PersonTools.READ, JSONObject().put("name", "karim haddad")).getString("page"))
        assertEquals("""["Karim Haddad"]""", run(PersonTools.READ, JSONObject()).getJSONArray("names").toString())
        assertFalse(run(PersonTools.READ, JSONObject().put("name", "Karim")).getBoolean("found"))
    }

    @Test fun aSecretIsNotKeptOnAPage() {
        run(PersonTools.WRITE, JSONObject().put("name", "A").put("page", "his password is Zx9!kkQ2"))
        assertFalse("Zx9!kkQ2" in pages.all().single().page)
    }
}
