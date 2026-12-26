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
        ChatMessage("user", "quasar budget of $id", at), ChatMessage("assistant", "noted", at + 1)), at, project = project)
    private val filler = ChatSession("fill", "fill", (1..30).flatMap {
        listOf(ChatMessage("user", "filler$it text", 1000L + it * 2), ChatMessage("assistant", "ok", 1001L + it * 2)) }, 2000)
    private val all = listOf(chat("villa", "Villa", 10), chat("shop", "Shop", 20), chat("free", "", 30), filler)
    private fun past(project: String?, index: ArchiveIndex?) = DeepMemory.pastConversations(
        ChatProject.reminded(all + filler.copy(id = "f2", project = "Villa"), project), "quasar budget", emptyList(), index)
        .joinToString("\n")

    @Test fun aChatIsRemindedOnlyOfItsOwnProjectWithAndWithoutTheIndex() {
        listOf(null, FakeArchive().also { ArchiveSearch.sync(all, it) }).forEach { index ->
            val villa = past("Villa", index)
            assertTrue(villa, villa.contains("of villa") && !villa.contains("of shop") && !villa.contains("of free"))
            val outside = past("", index)
            assertTrue(outside, outside.contains("of free") && !outside.contains("of villa") && !outside.contains("of shop"))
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

    @Test fun onlyAnExplicitRequestLeavesTheProject() = runBlocking {
        val asked = mutableListOf<String?>()
        val file = java.io.File.createTempFile("eagle-project", ".json").also { it.delete() }
        val tool = RecallNativeTool(SovereignMemory(MemoryStore(file)), retrieve = {
            asked += kotlin.coroutines.coroutineContext[ChatProject]?.name
            MemorySearch.Retrieval(KnowledgeAuthority.Outcome.NOT_FOUND, emptyList(), emptyList(), emptyList())
        })
        kotlinx.coroutines.withContext(ChatProject("Villa")) {
            tool.execute(JSONObject().put("query", "budget"))
            tool.execute(JSONObject().put("query", "budget").put("all_projects", true))
        }
        assertEquals(listOf("Villa", null), asked)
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
        assertEquals(setOf("The roof costs 900", "Prefers short answers"), known(" villa "))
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
        FactExtractor.apply(store, listOf(FactExtractor.Op.Add("Painter comes Monday", FactStore.Kind.FACT)), project = "Villa")
        assertEquals("Villa", store.all().single().project)
        assertTrue(ChatProject.knownIn(store.all(), "Shop").isEmpty())
        file.delete()
    }
}
