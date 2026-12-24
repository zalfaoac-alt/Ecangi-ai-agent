package org.ecangi.agent.iaaa

import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.iaaa.deepmemory.FakePhone
import org.ecangi.agent.iaaa.overnight.OvernightStore
import org.ecangi.agent.iaaa.selfimprove.FailureLog
import org.ecangi.agent.iaaa.selfimprove.ImprovementProposals
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** A2 (Dot's audit): a file that can neither be read nor moved aside is never written over, by any store. */
class SetAsideCallersTest {
    @get:Rule val tmp = TemporaryFolder()
    private val phone by lazy { FakePhone(tmp.root) }

    @Before fun start() = phone.start()

    @After fun stop() {
        StorageRecovery.rename = File::renameTo
        StorageRecovery.takeNotes()
        FakePhone.stop()
    }

    /** [use] reads and then writes, as the app does. First the move fails, then it works. */
    private fun check(name: String, folder: File = tmp.root, use: (File) -> Unit) {
        val file = File(folder, name).apply { writeText(DAMAGED) }
        StorageRecovery.rename = { _, _ -> false }
        runCatching { use(file) }
        assertEquals("$name is as it was", DAMAGED, file.readText())
        StorageRecovery.rename = File::renameTo
        runCatching { use(file) }
        val kept = folder.listFiles().orEmpty().filter { it.name.startsWith("$name.damaged-") }
        assertEquals("$name was kept", listOf(DAMAGED), kept.map { it.readText() })
    }

    @Test fun notesTasksAndPlan() {
        check("notes.json") { MemoryStore(it).run { save(load()) } }
        check("background_tasks.json") { BackgroundTaskStore(it.parentFile!!).delete("none") }
        check("plan.json") { OvernightStore(it).enqueue("task") }
        StorageRecovery.rename = { _, _ -> false }
        val plan = File(tmp.root, "plan2.json").apply { writeText(DAMAGED) }
        assertTrue("the screen shows none", OvernightStore(plan).snapshot().queue.isEmpty())
    }

    @Test fun improvementLogAndDecisions() {
        check("log.json") { FailureLog(it).record(FailureLog.Kind.entries.first(), "key", "example") }
        check("decisions.json") {
            ImprovementProposals.Decisions(it).set("id", ImprovementProposals.Status.entries.first())
        }
        StorageRecovery.rename = { _, _ -> false }
        val log = File(tmp.root, "log2.json").apply { writeText(DAMAGED) }
        assertTrue(FailureLog(log).all().isEmpty())
        assertTrue(ImprovementProposals.Decisions(log).all().isEmpty())
    }

    @Test fun conversations() {
        val file = File(phone.filesDir, "chat_sessions.json").apply { writeText(DAMAGED) }
        StorageRecovery.rename = { _, _ -> false }
        assertTrue(ChatHistoryManager.loadSessions(phone).isEmpty())
        assertTrue("shown as unreadable, so it is not saved over", ChatHistoryManager.unreadable)
        assertEquals(DAMAGED, file.readText())
    }

    private companion object { const val DAMAGED = "{broken" }
}
