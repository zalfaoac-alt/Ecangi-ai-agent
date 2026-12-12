package org.ecangi.agent.iaaa.deepmemory

import java.io.File
import java.time.LocalDate
import javax.crypto.KeyGenerator
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.SourceLedger
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.UsageLedger
import org.ecangi.agent.iaaa.cognitive.Lessons
import org.ecangi.agent.iaaa.projects.ProjectStore
import org.ecangi.agent.iaaa.selfimprove.FailureLog
import org.ecangi.agent.iaaa.selfimprove.ImprovementProposals.Status
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PhoneTransferFileTest {
    @get:Rule val tmp = TemporaryFolder()

    private class Phone(val dir: File) {
        val prefs = mutableMapOf<Pair<String, String>, Any>()
        val extras = BackupExtras.Stores.of(dir, object : BackupExtras.SettingsAccess {
            override fun read(store: String, key: String) = prefs[store to key]
            override fun writeIfAbsent(store: String, key: String, value: Any) = prefs.putIfAbsent(store to key, value) == null
        })
        val facts = FactStore(File(dir, "deepmemory/facts.json"))
        val summaries = SessionSummaries(File(dir, "deepmemory/summaries.json"))
        val projects = ProjectStore(File(dir, "projects.json"))
        val notes = SovereignMemory(MemoryStore(File(dir, "sovereign_memory.json")), MemoryStore(File(dir, "sovereign_memory_trash.json")))
        val history = File(dir, "chat_sessions.json")

        suspend fun snapshot(): JSONObject {
            val sessions = ChatHistoryManager.deserialize(SecureJson.text(history) ?: "[]")
            return MemoryBackup.build(facts.toJson(), summaries.toJson(), sessions, now = 1)
                .put("version", 2).put(ExplicitMemoryBackup.FIELD, ExplicitMemoryBackup.encode(notes.snapshotForBackup()))
                .put("projects", JSONArray().apply { projects.all().forEach { put(ProjectStore.encode(it)) } })
                .put(BackupExtras.FIELD, BackupExtras.export(extras))
        }

        suspend fun restore(archive: ByteArray, pass: CharArray) {
            val input = MemoryRestoreInput.parse(MemoryBackup.openBytes(archive, pass))
            facts.mergeFrom(input.facts)
            summaries.mergeFrom(input.summaries)
            projects.mergeFrom(input.projects)
            val mine = ChatHistoryManager.deserialize(SecureJson.text(history) ?: "[]")
            SecureJson.write(history, ChatHistoryManager.serialize(MemoryBackup.mergeSessions(mine, input.sessions)))
            notes.mergeBackup(requireNotNull(input.explicit))
            BackupExtras.restore(extras, requireNotNull(input.extras))
        }

        suspend fun seed() {
            facts.add("Synthetic preference", FactStore.Kind.PROFILE, now = 1)
            summaries.put("chat", 2, "Synthetic summary")
            val chat = ChatSession("chat", "Fixture", listOf(ChatMessage("user", "Synthetic message", timestamp = 5)), 5)
            SecureJson.write(history, ChatHistoryManager.serialize(listOf(chat)))
            val project = projects.create("Fixture project", "Objective", now = 3)
            projects.addEntry(project.id, "decision", "Synthetic decision", now = 4)
            notes.remember("label", "Synthetic note")
            notes.remember(Lessons.key("Show dates"), "Show dates")
            notes.forget(notes.remember("discarded", "Trash fixture").id)
            extras.schedules.add(true, "09:10", "Synthetic reminder", "1,3")
            extras.usage.mergeDays(mapOf(LocalDate.parse("2026-12-01") to UsageLedger.Day(1, 2, 3, 4)))
            extras.sources.mergeFrom(listOf(SourceLedger.Entry("src", "https://example.org/test", 12, 200, "a".repeat(64), 5)))
            extras.events.record(FailureLog.Kind.TOOL_FAILURE, "fixture", "sample", now = 3)
            extras.decisions.set("fixture", Status.LATER)
            BackupExtras.SETTINGS.forEach { s ->
                prefs[s.store to s.key] = if (s.type == BackupExtras.Type.BOOLEAN) true else requireNotNull(s.allowed).sorted().first()
            }
        }
    }

    @Test fun allPortableRecordsSurviveUnrelatedDeviceKeysAndBadInputsChangeNothing() = runBlocking {
        fun key() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val oldKey = key()
        val newKey = key()
        val pass = "synthetic transfer pass".toCharArray()
        try {
            DeviceKey.override = { oldKey }
            val old = Phone(tmp.newFolder())
            old.seed()
            val expected = old.snapshot()
            val salt = MemoryCrypto.newSalt()
            val archive = MemoryBackup.seal(MemoryCrypto.passphraseKey(pass, salt), salt, expected.toString())
            assertTrue(old.dir.deleteRecursively())
            old.prefs.clear()
            DeviceKey.override = { newKey }
            val fresh = Phone(tmp.newFolder())
            fresh.restore(archive, pass)
            assertTrue(expected.similar(fresh.snapshot()))
            assertTrue(fresh.extras.schedules.transferSnapshot().single().awaitingActivation)
            val sealedFiles = fresh.dir.walk().filter(File::isFile).associate { it to it.readBytes().toList() }
            val preferences = fresh.prefs.toMap()
            for ((data, password) in listOf(archive to "incorrect".toCharArray(), archive.copyOf(archive.size / 2) to pass,
                archive.copyOf().apply { this[lastIndex] = (last().toInt() xor 1).toByte() } to pass)) {
                assertTrue(runCatching { fresh.restore(data, password) }.isFailure)
                assertEquals(sealedFiles, fresh.dir.walk().filter(File::isFile).associate { it to it.readBytes().toList() })
                assertEquals(preferences, fresh.prefs)
            }
        } finally {
            DeviceKey.override = null
        }
    }
}
