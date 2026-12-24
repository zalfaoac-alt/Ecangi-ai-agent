package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.projects.ProjectStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The presence-only report (no sealed baseline): what a checkpoint written by an earlier version can still prove. */
class MemoryRestoreVerificationMoreTest {
    private lateinit var dir: File
    private val key = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Before fun setUp() { dir = Files.createTempDirectory("mrv-more").toFile(); DeviceKey.override = { key } }
    @After fun tearDown() { DeviceKey.override = null; dir.deleteRecursively() }

    private fun store() = FactStore(File(dir, "deepmemory/facts.json"))
    private fun emptyNotes() = SovereignMemory.Snapshot(emptyList(), emptyList())

    private fun fact(id: String, text: String, updated: Long) = JSONObject().put("id", id).put("text", text)
        .put("kind", "FACT").put("created", 1).put("updated", updated)

    private fun project(id: String, entries: JSONArray = JSONArray()) = JSONObject().put("id", id).put("name", "N$id")
        .put("objective", "o").put("state", "s").put("stage", "DRAFT").put("status", "ACTIVE")
        .put("entries", entries).put("history", JSONArray()).put("updated", 1)

    private fun input(
        facts: JSONArray = JSONArray(),
        summaries: JSONObject = JSONObject(),
        sessions: List<ChatSession> = emptyList(),
        projects: JSONArray = JSONArray(),
        explicit: SovereignMemory.Snapshot? = null
    ) = MemoryRestoreInput(facts, summaries, sessions, projects, explicit)

    private fun actual(
        facts: FactStore,
        summaries: JSONObject = JSONObject(),
        sessions: List<ChatSession> = emptyList(),
        projects: List<ProjectStore.Project> = emptyList(),
        notes: SovereignMemory.Snapshot? = emptyNotes()
    ) = MemoryRestoreVerification.Actual(facts, summaries, sessions, projects, notes, null)

    @Test fun withoutABaselineAbsentFactsAreCountedAndSecretsAndBrokenRowsAreIgnored() {
        val rows = JSONArray().put(fact("f1", "likes green tea", 4))
            .put(fact("f2", "password: hunter22", 4)).put(JSONObject().put("text", "no identifier"))
        val facts = store()
        val before = MemoryRestoreVerification.verify(input(facts = rows), actual(facts), null)
        assertEquals(listOf("facts (1)"), before.missing)
        assertEquals(0, before.restored)
        assertEquals(0, before.preserved)
        facts.mergeFrom(JSONArray().put(fact("f1", "likes green tea", 4)))
        assertEquals(emptyList<String>(), MemoryRestoreVerification.missing(input(facts = rows), actual(facts)))
    }

    @Test fun withoutABaselineSummariesConversationsAndProjectsAreCountedByWhatIsAbsent() {
        val wanted = JSONObject().put("s1", JSONObject().put("covered", 5).put("text", "x"))
            .put("s2", JSONObject().put("covered", 2).put("text", "y"))
        val have = JSONObject().put("s2", JSONObject().put("covered", 2).put("text", "y"))
        val m1 = ChatMessage("user", "hi", 1)
        val m2 = ChatMessage("assistant", "yo", 2)
        val sessions = listOf(ChatSession("c1", "t", listOf(m1, m2), 2), ChatSession("c2", "t", listOf(m1, m2), 2))
        val mine = listOf(ChatSession("c2", "t", listOf(m1), 1))
        val entry = JSONObject().put("id", "e2").put("kind", "note").put("text", "z").put("at", 1)
        val projects = JSONArray().put(project("p1")).put(project("p2", JSONArray().put(entry)))
            .put(JSONObject().put("name", "no id"))
        val own = listOf(ProjectStore.decode(project("p2")))
        val found = MemoryRestoreVerification.missing(
            input(summaries = wanted, sessions = sessions, projects = projects), actual(store(), have, mine, own))
        assertEquals(listOf("summaries (1)", "conversations (4)", "projects (2)"), found)
    }

    @Test fun withoutABaselineExplicitNotesSkipSecretsAndDeletedAndReportUnreadableNotes() {
        val city = SovereignMemory.Entry("n1", "city", "Beirut", 1)
        val trashed = SovereignMemory.Entry("n2", "pet", "cat", 2)
        val secret = SovereignMemory.Entry("n3", "password", "hunter22", 3)
        val deletedOne = SovereignMemory.Entry("n4", "old", "value", 4)
        val wanted = SovereignMemory.Snapshot(listOf(city, secret, deletedOne), listOf(trashed))
        val here = SovereignMemory.Snapshot(emptyList(), emptyList(), setOf("n4"))
        assertEquals(listOf("explicit notes (2)"),
            MemoryRestoreVerification.missing(input(explicit = wanted), actual(store(), notes = here)))
        assertEquals(listOf("explicit notes (unreadable)"),
            MemoryRestoreVerification.missing(input(explicit = wanted), actual(store(), notes = null)))
        val complete = SovereignMemory.Snapshot(listOf(city), listOf(trashed), setOf("n4"))
        assertEquals(emptyList<String>(),
            MemoryRestoreVerification.missing(input(explicit = wanted), actual(store(), notes = complete)))
    }

    @Test fun withoutABaselineTheResultCarriesOnlyTheMissingList() {
        val result = MemoryRestoreVerification.verify(input(), actual(store()), null)
        assertEquals(emptyList<String>(), result.missing)
        assertEquals(0, result.excluded)
        val rows = JSONArray().put(project("px"))
        val damaged = MemoryRestoreVerification.verify(input(projects = rows), actual(store()), null)
        assertEquals(listOf("projects (1)"), damaged.missing)
    }
}
