package org.ecangi.agent.iaaa.execution

import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.deepmemory.FakePhone
import org.ecangi.agent.iaaa.deepmemory.InMemoryVault
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExecutionProjectBoundaryTest {
    @get:Rule val folder = TemporaryFolder()

    @After fun close() {
        SecureJson.vault = null
        SecureJson.vaultAuthority = false
        FakePhone.stop()
        SteadyClock.read = { null }
    }

    @Test fun modelTaskStatusDoesNotExposeAnotherProjectsGoalOrReport() = runBlocking {
        val phone = FakePhone(folder.root)
        phone.start()
        val store = ExecutionTasks.store(phone)
        val steps = listOf(ExecutionStore.Step("s", "read", "arithmetic", "{}", "verified"))
        store.create("SYNTHETIC_FOREIGN_GOAL", "read", steps, project = "Work")
        store.create("SYNTHETIC_OWN_GOAL", "read", steps, project = "Home")
        val status = requireNotNull(ExecutionTools.pick(ExecutionModule(phone).tools, "task_status"))
        val raw = withContext(org.ecangi.agent.iaaa.deepmemory.ChatProject("Home")) { status.execute(JSONObject()) }
        assertTrue("same project goal remains visible", raw.contains("SYNTHETIC_OWN_GOAL"))
        assertFalse("other project goal cannot reach the model", raw.contains("SYNTHETIC_FOREIGN_GOAL"))
    }

    @Test fun reopenedTaskUsesItsExactProjectForBothActualBuiltInFileReaders() = runBlocking {
        val phone = FakePhone(folder.root)
        phone.start()
        SecureJson.vault = InMemoryVault(phone.filesDir)
        val chat = ChatSession("work", "Work", listOf(ChatMessage("user", "attached", 1, attachment = "note.txt"),
            ChatMessage("assistant", "saved", 2, outputs = listOf("agent_outputs/report.txt"))), 2, project = "Work")
        SecureJson.write(File(phone.filesDir, "chat_sessions.json"), ChatHistoryManager.serialize(listOf(chat)))
        File(phone.filesDir, "documents").apply { mkdirs() }.resolve("note.txt").writeText("SYNTHETIC_WORK_NOTE")
        File(phone.filesDir, "agent_outputs").apply { mkdirs() }.resolve("report.txt").writeText(
            "SYNTHETIC_WORK_REPORT")
        val taskFile = File(folder.root, "fixture-tasks.json")
        val step = ExecutionStore.Step("step", "read", "read_document", "{}", "checked")
        val store = ExecutionStore(taskFile)
        val work = store.create("read", "read my project's notes", listOf(step), project = "Work")
        val home = store.create("read", "read my project's notes", listOf(step), project = "Home")
        val legacy = store.create("read", "read my notes", listOf(step))
        assertNull(store.note(work.id, "scope change") { it.copy(project = "Home") })
        val reopened = ExecutionStore(taskFile)
        assertEquals("Work", reopened.get(work.id)?.project)
        assertEquals("", reopened.get(legacy.id)?.project)
        val tools = ExecutionTools.builtIn(phone)
        for ((name, file, marker) in listOf(Triple("read_document", "note.txt", "SYNTHETIC_WORK_NOTE"),
            Triple("read_saved_file", "report.txt", "SYNTHETIC_WORK_REPORT"))) {
            val reader = requireNotNull(ExecutionTools.pick(tools, name))
            suspend fun read(id: String): String = withContext(
                ExecutionTools.taskContext(requireNotNull(reopened.get(id)), attended = false)) {
                reader.execute(JSONObject().put("filename", file))
            }
            assertTrue(name, marker in read(work.id))
            assertFalse(name, marker in read(home.id))
            assertFalse(name, marker in read(legacy.id))
        }
    }
}
