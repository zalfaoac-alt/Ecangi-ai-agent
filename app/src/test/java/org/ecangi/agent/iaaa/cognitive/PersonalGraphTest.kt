package org.ecangi.agent.iaaa.cognitive

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonalGraphTest {
    private val records = listOf(
        PersonalGraph.Record("brother: Sami works at Acme\n[about: Sami; Acme]", "note"),
        PersonalGraph.Record("Acme is opening an office in Dubai in March\n[about: Acme; Dubai]", "note"),
        PersonalGraph.Record("PROJECT «Eagle» — objective: personal agent", "project"),
        PersonalGraph.Record("favourite colour: blue", "note"))

    @Test fun tagsAreReadInAnyOfTheUsualSeparators() {
        assertEquals(listOf("Sami", "Acme"), PersonalGraph.tags("x\n[about: Sami; Acme]"))
        assertEquals(listOf("سامي", "أكمي"), PersonalGraph.tags("[about: سامي، أكمي]"))
    }

    /** «Sami» leads to Acme, and Acme to its Dubai office: what he said months apart comes back together. */
    @Test fun askingAboutOneNameBringsBackWhatIsLinkedTwoStepsAway() {
        val r = PersonalGraph.connect(listOf("Sami"), records)
        assertEquals(1, r.direct.getValue("Sami").size)
        val acme = r.linked.single { it.name == "Acme" }
        assertEquals("Sami", acme.via)
        assertTrue(acme.records.single().text.contains("Dubai"))
        assertTrue(r.linked.none { it.name == "Sami" })
        val json = JSONObject(PersonalGraph.json(r))
        assertEquals("Acme", json.getJSONArray("linked").getJSONObject(0).getString("name"))
    }

    @Test fun anUntaggedProjectIsFoundByItsNameAndNothingIsInvented() {
        assertEquals(1, PersonalGraph.connect(listOf("eagle"), records).direct.getValue("eagle").size)
        val none = PersonalGraph.connect(listOf("Nadia"), records)
        assertTrue(none.direct.getValue("Nadia").isEmpty() && none.linked.isEmpty())
    }
}
