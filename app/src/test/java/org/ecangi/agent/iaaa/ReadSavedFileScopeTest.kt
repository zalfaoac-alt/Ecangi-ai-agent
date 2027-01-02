package org.ecangi.agent.iaaa

import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.deepmemory.ChatProject
import org.ecangi.agent.iaaa.deepmemory.FakePhone
import org.ecangi.agent.iaaa.deepmemory.InMemoryVault
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.execution.StepVerifier
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReadSavedFileScopeTest {
    @get:Rule val folder = TemporaryFolder()

    @After fun close() {
        SecureJson.vault = null
        SecureJson.vaultAuthority = false
        SecureJson.vaultForeign = false
        FakePhone.stop()
    }

    @Test fun alternateSavedFileToolCannotBypassProjectIsolation() = runBlocking {
        val phone = FakePhone(folder.root)
        phone.start()
        SecureJson.vault = InMemoryVault(phone.filesDir)
        val chat = ChatSession("synthetic", "Work chat", listOf(ChatMessage("assistant", "saved", 1,
            outputs = listOf("agent_outputs/report.txt"))), 1, project = "Work")
        SecureJson.write(File(phone.filesDir, "chat_sessions.json"), ChatHistoryManager.serialize(listOf(chat)))
        val output = File(phone.filesDir, "agent_outputs").apply { mkdirs() }.resolve("report.txt")
        output.writeText("SYNTHETIC_WORK_ONLY")
        val tool = ReadFileNativeTool(phone)
        val args = JSONObject().put("filename", "report.txt")
        assertTrue("test history actually exists", ChatHistoryManager.loadSessions(phone).single().project == "Work")
        val other = withContext(ChatProject("Home") + PhoneIntents.Owner("summarize my current project")) {
            tool.execute(args) }
        assertFalse("alternate tool leaked another project's file", other.contains("SYNTHETIC_WORK_ONLY"))
        val mine = withContext(ChatProject("Work") + PhoneIntents.Owner("summarize my project")) { tool.execute(args) }
        assertTrue("same project must still read its saved file", mine.contains("SYNTHETIC_WORK_ONLY"))
        SecureJson.vaultForeign = true
        val unreadable = withContext(ChatProject("Home") + PhoneIntents.Owner("summarize my project")) {
            tool.execute(args) }
        assertFalse("unknown history is not permission", unreadable.contains("SYNTHETIC_WORK_ONLY"))
    }

    @Test fun namingADifferentQualifiedFileCannotAuthorizeTheForeignSavedFile() = runBlocking {
        val phone = FakePhone(folder.root)
        phone.start()
        SecureJson.vault = InMemoryVault(phone.filesDir)
        val chat = ChatSession("work", "Work", listOf(ChatMessage("assistant", "saved", 1,
            outputs = listOf("agent_outputs/report.txt"))), 1, project = "Work")
        SecureJson.write(File(phone.filesDir, "chat_sessions.json"), ChatHistoryManager.serialize(listOf(chat)))
        File(phone.filesDir, "agent_outputs").apply { mkdirs() }.resolve("report.txt").writeText("SYNTHETIC_WORK_ONLY")
        File(phone.filesDir, "documents/created").apply { mkdirs() }.resolve("report.txt").writeText(
            "SYNTHETIC_OTHER_FILE")
        val tool = ReadFileNativeTool(phone)
        val args = JSONObject().put("filename", "report.txt")
        suspend fun read(words: String) = withContext(ChatProject("Home") + PhoneIntents.Owner(words)) {
            tool.execute(args) }
        assertFalse("different explicitly named file", read("open created/report.txt").contains("SYNTHETIC_WORK_ONLY"))
        assertFalse("bare name is physically ambiguous", read("open report.txt").contains("SYNTHETIC_WORK_ONLY"))
        assertTrue("exact owner-named file", read("open agent_outputs/report.txt").contains("SYNTHETIC_WORK_ONLY"))
    }

    @Test fun aliasedOutputDirectoryCannotBeUsedToReadAnotherPrivateFolder() = runBlocking {
        val phone = FakePhone(folder.root)
        phone.start()
        val privateDir = File(phone.filesDir, "synthetic-memory").apply { mkdirs() }
        File(privateDir, "report.txt").writeText("SYNTHETIC_PRIVATE_ONLY")
        java.nio.file.Files.createSymbolicLink(File(phone.filesDir, "agent_outputs").toPath(), privateDir.toPath())
        val result = runCatching { ReadFileNativeTool(phone).execute(JSONObject().put("filename", "report.txt")) }
        assertFalse(result.getOrNull().orEmpty().contains("SYNTHETIC_PRIVATE_ONLY"))
    }

    @Test fun aliasedOutputDirectoryCannotBeUsedToWriteAnotherPrivateFolder() = runBlocking {
        val phone = FakePhone(folder.root)
        phone.start()
        val privateDir = File(phone.filesDir, "synthetic-memory").apply { mkdirs() }
        java.nio.file.Files.createSymbolicLink(File(phone.filesDir, "agent_outputs").toPath(), privateDir.toPath())
        runCatching { SaveToFileNativeTool(phone).execute(JSONObject().put("filename", "report.txt").put("content",
            "synthetic write")) }
        assertFalse("protected fixture folder must not be written", File(privateDir, "report.txt").exists())
    }

    /** GPT G30-01: an empty file he asked for is written, read back and proven; an unproven one is not. */
    @Test fun anEmptyFileHeAskedForIsProvenAndNotCalledAFailure() = runBlocking {
        val phone = FakePhone(folder.root)
        phone.start()
        val asked = JSONObject().put("filename", "a.txt").put("content", "")
        val out = SaveToFileNativeTool(phone).execute(asked)
        assertEquals(0L, File(phone.filesDir, "agent_outputs/a.txt").length())
        val record = { o: String -> ToolExecutionRecord("1", "save_to_file", true, o) }
        assertEquals(out, StepVerifier.Status.VERIFIED, ExecutionOutcomeGuard.verdict(record(out), asked).status)
        assertEquals(listOf("agent_outputs/a.txt"), ExecutionOutcomeGuard.savedFiles(listOf(record(out))))
        val bare = JSONObject(out).apply { remove("content_sha256") }.toString()
        assertFalse(ExecutionOutcomeGuard.verdict(record(bare), asked).ok)
    }
}
