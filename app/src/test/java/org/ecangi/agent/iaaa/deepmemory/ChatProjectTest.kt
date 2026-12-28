package org.ecangi.agent.iaaa.deepmemory

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.tools.RecallNativeTool
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.coroutineContext

/** CHT-20: what was said in one project is not brought into another. */
class ChatProjectTest {
    private fun chat(id: String, project: String, at: Long) = ChatSession(id, id, listOf(
        ChatMessage("user", "quasar budget of $id", at), ChatMessage("assistant", "noted", at + 1)), at,
        project = project)
    private val filler = ChatSession("fill", "fill", (1..30).flatMap {
        listOf(ChatMessage("user", "filler$it text", 1000L + it * 2), ChatMessage("assistant", "ok", 1001L + it * 2)) },
            2000)
    private val all = listOf(chat("villa", "Villa", 10), chat("shop", "Shop", 20), chat("free", "", 30), filler)
    private fun past(project: String?, index: ArchiveIndex?) = DeepMemory.pastConversations(
        ChatProject.reminded(all + filler.copy(id = "f2", project = "Villa"), project), "quasar budget", emptyList(),
        index)
        .joinToString("\n")

    @Test fun aChatIsRemindedOnlyOfItsOwnProjectWithAndWithoutTheIndex() {
        listOf(null, FakeArchive().also { ArchiveSearch.sync(all, it) }).forEach { index ->
            val villa = past("Villa", index)
            assertTrue(villa, villa.contains("of villa") && !villa.contains("of shop") && !villa.contains("of free"))
            val outside = past("", index)
            assertTrue(outside, outside.contains("of free") && !outside.contains("of villa") &&
                !outside.contains("of shop"))
        }
        assertEquals(all, ChatProject.reminded(all, null))
    }

    @Test fun aSearchFromOutsideReachesEveryChatAndSaysTheProject() {
        assertEquals(all, ChatProject.searched(all, ""))
        assertEquals(listOf("shop"), ChatProject.searched(all, "Shop").map { it.id })
        assertEquals("[project: Shop] row", ChatProject.labelled("row", "Shop"))
        assertEquals("row", ChatProject.labelled("row", ""))
        assertTrue(ChatProject.same(" My  Villa ", "my villa"))
        assertFalse(ChatProject.same("Villa", "Villa 2"))
    }

    /** Dot S2-02: the model may ask for every project; only he can say yes. */
    @Test fun onlyHisYesLeavesTheProject() = runBlocking {
        val asked = mutableListOf<String?>()
        val file = java.io.File.createTempFile("eagle-project", ".json").also { it.delete() }
        val tool = RecallNativeTool(SovereignMemory(MemoryStore(file)), retrieve = {
            asked += kotlin.coroutines.coroutineContext[ChatProject]?.name
            MemorySearch.Retrieval(KnowledgeAuthority.Outcome.NOT_FOUND, emptyList(), emptyList(), emptyList())
        })
        var cards = 0
        fun card(yes: Boolean) = org.ecangi.agent.cleanv2.OtherProjectConsent(
            object : org.ecangi.agent.iaaa.ToolAuthorization {
            override suspend fun approved(call: org.ecangi.agent.iaaa.NativeToolCall, arguments: JSONObject): Boolean {
                cards++; return yes }
        })
        val wide = JSONObject().put("query", "budget").put("all_projects", true)
        kotlinx.coroutines.withContext(ChatProject("Villa")) {
            tool.execute(JSONObject().put("query", "budget"))
            assertTrue("scope" in tool.execute(wide))
            kotlinx.coroutines.withContext(card(false)) { tool.execute(wide) }
            assertEquals(1, cards)
            kotlinx.coroutines.withContext(card(true)) { assertFalse("scope" in tool.execute(wide));
                tool.execute(wide) }
            assertEquals("a yes is asked once in a turn", 2, cards)
        }
        kotlinx.coroutines.withContext(ChatProject("")) { tool.execute(wide) }
        assertEquals(2, cards)
        assertEquals(listOf("Villa", "Villa", "Villa", null, null, null), asked)
        file.delete(); Unit
    }

    /** CHT-20: what he says in one project is learned for that project; what is about him is his everywhere. */
    @Test fun aFactLearnedInAProjectStaysThere() {
        val file = java.io.File.createTempFile("eagle-facts", ".json").also { it.delete() }
        val store = FactStore(file)
        fun add(text: String, kind: FactStore.Kind, project: String?) = store.add(text, kind, "owner",
            status = FactStore.Status.CONFIRMED, project = ChatProject.ofFact(kind, null, project))
        add("The roof costs 900", FactStore.Kind.FACT, "Villa")
        add("The shelf costs 70", FactStore.Kind.FACT, "Shop")
        add("Prefers short answers", FactStore.Kind.PROFILE, "Villa")
        fun known(project: String?) = ChatProject.knownIn(store.all(), project).map { it.text }.toSet()
        assertEquals(setOf("The roof costs 900", "Prefers short answers"), known("Villa"))
        assertEquals("A fuzzy label cannot authorize a different stored project's facts",
            setOf("Prefers short answers"), known(" villa "))
        assertEquals(setOf("Prefers short answers"), known(""))
        assertEquals(3, known(null).size)
        assertEquals("a search from outside reaches all", 3, ChatProject.foundIn(store.all(), "").size)
        assertEquals("", ChatProject.ofFact(FactStore.Kind.FACT, "residence", "Villa"))
        // The same words said in the other project too: no longer only the first one's.
        add("The roof costs 900", FactStore.Kind.FACT, "Shop")
        assertTrue("The roof costs 900" in known("Shop") && "The roof costs 900" in known("Villa"))
        file.delete()
    }

    @Test fun factsFromTheModelAlsoStayInTheirProject() {
        val file = java.io.File.createTempFile("eagle-facts", ".json").also { it.delete() }
        val store = FactStore(file)
        FactExtractor.apply(store, listOf(FactExtractor.Op.Add("Painter comes Monday", FactStore.Kind.FACT)),
            project = "Villa")
        assertEquals("Villa", store.all().single().project)
        assertTrue(ChatProject.knownIn(store.all(), "Shop").isEmpty())
        file.delete()
    }

    /** Dot S2-02: the same words in two projects are not his word to tell a third. */
    @Test fun twoProjectsSayingTheSameTellNoThird() {
        val file = java.io.File.createTempFile("eagle-facts", ".json").also { it.delete() }
        val store = FactStore(file)
        fun say(project: String) = store.add("The prototype uses cedar", FactStore.Kind.FACT, "owner",
            status = FactStore.Status.CONFIRMED, project = project)
        say("A"); say("B"); say("B")
        fun known(project: String) = ChatProject.knownIn(store.all(), project).size
        assertEquals(listOf(1, 1, 0, 0), listOf("A", "B", "C", "").map(::known))
        val copy = FactStore(java.io.File.createTempFile("eagle-copy", ".json").also { it.delete() })
        copy.mergeFrom(store.toJson()); copy.mergeFrom(store.toJson())
        assertEquals("a restore keeps both projects, once each", setOf("A", "B"), copy.all().map { it.project }.toSet())
        assertEquals(2, copy.all().size)
        say("")
        assertEquals("said outside projects, it is his in general", 1, known("C"))
        file.delete(); Unit
    }
}
