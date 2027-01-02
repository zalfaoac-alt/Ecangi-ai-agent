package org.ecangi.agent.iaaa.skills

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.execution.ExecutionPolicy
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SkillToolTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun run(store: SkillStore, id: String = "") = JSONObject(
        runBlocking { SkillTool { store }.execute(JSONObject().put("id", id)) })

    @Test fun itListsOpensAndOnlyReads() {
        val store = SkillStore(File(tmp.root, "s.json"))
        val s = store.keep(null, Skill("", "T", "W", listOf("one", "two")))!!
        assertEquals(1, run(store).getJSONArray("ways").length())
        assertEquals("one", run(store, s.id).getJSONArray("steps").getString(0))
        assertEquals("error", run(store, "x").getString("status"))
        assertTrue(SkillTool.hint(store.all())!!.contains("id ${s.id} · T · W"))
        assertEquals(ExecutionPolicy.Level.READ, ExecutionPolicy.levelOf(SkillTool.NAME))
    }
}
