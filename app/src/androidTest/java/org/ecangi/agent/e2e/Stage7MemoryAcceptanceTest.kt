package org.ecangi.agent.e2e

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.ecangi.agent.iaaa.deepmemory.MemoryBackupGeneration
import org.ecangi.agent.iaaa.deepmemory.MemoryBackupManifest
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.projects.ProjectTools
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files

import org.ecangi.agent.iaaa.deepmemory.MemoryRestoreJournal
import org.ecangi.agent.iaaa.deepmemory.StagedMemoryRestore
import org.ecangi.agent.iaaa.deepmemory.SessionSummaries
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class Stage7MemoryAcceptanceTest {
    @Test fun interruptedRestoreHidesPartialStateFromEveryStoreAndColdRecoveryFinishes() {
        val android = InstrumentationRegistry.getInstrumentation().targetContext
        DeviceKey.init(android)
        assertNotNull(DeviceKey.get())
        val temp = Files.createTempDirectory(android.cacheDir.toPath(), "stage7-interruption-").toFile()
        val live = profile(android, File(temp, "live"))
        val prepared = profile(android, File(temp, "prepared"))
        try {
            val facts = DeepMemory.facts(live)
            facts.add("Old synthetic fact", FactStore.Kind.FACT, source = "owner")
            DeepMemory.summaries(live).put("chat", 4, "old summary")
            DeepMemory.facts(prepared).add("New synthetic fact", FactStore.Kind.FACT, source = "owner")
            SessionSummaries(File(prepared.filesDir, "deepmemory/summaries.json")).put("chat", 8, "new summary")
            val paths = listOf("deepmemory/facts.json", "deepmemory/summaries.json")
            val after = paths.associateWith { File(prepared.filesDir, it).readBytes() }
            val taskSentinel = File(live.filesDir, "execution/tasks.json").also { it.parentFile!!.mkdirs(); it.writeText("untouched") }
            val transaction = MemoryRestoreJournal.CheckedTransaction { boundary, _ ->
                if (boundary == MemoryRestoreJournal.Boundary.AFTER_INSTALL) throw IOException("synthetic interruption")
            }
            assertTrue(runCatching { transaction.commit(live.filesDir, after) }.exceptionOrNull() is IOException)
            assertTrue(runCatching { facts.all() }.exceptionOrNull() is SecureJson.Damaged)
            assertTrue(runCatching { ProjectTools.store(live).all() }.exceptionOrNull() is SecureJson.Damaged)
            assertTrue(ChatHistoryManager.loadSessions(live).isEmpty())
            assertTrue(ChatHistoryManager.unreadable)
            val summary = DeepMemory.summaries(live)
            assertNull(summary.get("chat"))
            assertTrue(summary.damaged)
            assertTrue(StagedMemoryRestore.recoverPending(live))
            assertFalse(StagedMemoryRestore.recoverPending(live))
            assertEquals("New synthetic fact", facts.all().single().text)
            assertEquals("new summary", summary.get("chat")?.text)
            assertEquals("untouched", taskSentinel.readText())
            assertTrue(ProjectTools.store(live).all().isEmpty())
            ChatHistoryManager.loadSessions(live)
            assertFalse(ChatHistoryManager.unreadable)
        } finally { temp.deleteRecursively() }
    }

    @Test fun explicitMemoryMoveAndRestoreAreVisibleAsOneEncryptedGeneration() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        DeviceKey.init(context)
        assertNotNull(DeviceKey.get())
        val dir = Files.createTempDirectory(context.cacheDir.toPath(), "stage7-explicit-").toFile()
        try {
            val primary = File(dir, "sovereign_memory.json")
            fun reopened() = SovereignMemory(MemoryStore(primary))
            val note = reopened().remember("synthetic-key", "synthetic-value")
            assertTrue(reopened().forget(note.id))
            assertEquals(emptyList<SovereignMemory.Entry>() to listOf(note), reopened().snapshot())
            assertTrue(MemoryCrypto.isSealed(primary.readBytes()))
            assertTrue(reopened().restore(note.id))
            assertEquals(listOf(note) to emptyList<SovereignMemory.Entry>(), reopened().snapshot())
            assertTrue(MemoryCrypto.isSealed(File(primary.path + ".prev").readBytes()))
        } finally { dir.deleteRecursively() }
        Unit
    }

    @Test fun damagedPrimaryRecoversItsEncryptedPredecessorAndNeverPublishesCorruptionAsEmpty() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        DeviceKey.init(context)
        assertNotNull("Android Keystore must be available to this isolated emulator", DeviceKey.get())
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "stage7-fixture").toFile()
        try {
            val file = File(root, "entries.json")
            val previous = File(file.path + ".prev")
            val trash = MemoryStore(File(root, "trash.json"))
            val memory = SovereignMemory(MemoryStore(file), trash)
            val first = memory.remember("synthetic", "safe")
            memory.remember("synthetic-2", "later")
            val before = previous.readBytes()
            assertTrue(MemoryCrypto.isSealed(before))
            file.writeText("[{}]")
            val restarted = SovereignMemory(MemoryStore(file), trash)
            assertEquals(listOf(first), restarted.recallAll())
            restarted.remember("new", "verified")
            assertArrayEquals(before, previous.readBytes())
            assertTrue(MemoryCrypto.isSealed(file.readBytes()))
            assertEquals("[{}]", root.listFiles()!!.single { it.name.startsWith("entries.json.damaged-") }.readText())
            file.writeText("{bad-primary")
            previous.writeText("{bad-predecessor")
            val damaged = SovereignMemory(MemoryStore(file), trash)
            assertTrue(runCatching { damaged.count() }.exceptionOrNull() is SecureJson.Damaged)
            assertTrue(runCatching { damaged.remember("never", "overwrites") }.exceptionOrNull() is SecureJson.Damaged)
            assertEquals("{bad-primary", file.readText())
            assertEquals("{bad-predecessor", previous.readText())
        } finally { root.deleteRecursively() }
        Unit
    }

    /** Only the destination adapter is substituted; snapshot, crypto, restore, and stores are production code. */
    @Test fun restoreVerifiedGenerationIntoCleanProfileAndRejectCorruptCopy() {
        val android = InstrumentationRegistry.getInstrumentation().targetContext
        val testRoot = Files.createTempDirectory(android.cacheDir.toPath(), "clean-memory-restore").toFile()
        val source = profile(android, File(testRoot, "source"))
        val target = profile(android, File(testRoot, "target"))
        val destination = File(testRoot, "backup").also { assertTrue(it.mkdir()) }
        val taskPath = "execution/tasks.json"
        val pass = "synthetic-passphrase-17".toCharArray()
        val sourcePrefs = source.getSharedPreferences("deepmemory", Context.MODE_PRIVATE)
        try {
            DeviceKey.init(android)
            assertNotNull(DeviceKey.get())
            val sourceTasks = File(source.filesDir, taskPath).also { it.parentFile!!.mkdirs() }
            sourceTasks.writeText("DO_NOT_EXPORT_SYNTHETIC_TASK")
            val facts = DeepMemory.facts(source)
            val fact = requireNotNull(facts.add("Synthetic old profile", FactStore.Kind.PROFILE, status = FactStore.Status.CONFIRMED))
            assertNotNull(facts.update(fact.id, "Synthetic corrected profile"))
            val trashed = requireNotNull(facts.add("Synthetic fact in trash", FactStore.Kind.FACT))
            assertTrue(facts.trash(trashed.id))
            val confirmedFacts = facts.all(includeTrashed = true)
            val session = ChatSession("fixture-session", "Synthetic conversation",
                listOf(ChatMessage("user", "Synthetic hello", 10L), ChatMessage("assistant", "Synthetic response", 11L)), 11L)
            assertTrue(ChatHistoryManager.saveSessions(source, listOf(session)))
            DeepMemory.summaries(source).put(session.id, 2, "Synthetic summary")
            val projects = ProjectTools.store(source)
            val project = projects.create("Synthetic project", "No external actions")
            assertNotNull(projects.addEntry(project.id, "decision", "Keep the fixture local"))
            val snapshotProjects = projects.all()
            assertTrue(MemoryBackup.setPassphrase(source, pass))

            val name = requireNotNull(MemoryBackup.publish(source, testDirectory(destination), 17L))
            val backup = File(destination, name)
            val encrypted = backup.readBytes()
            assertTrue(MemoryCrypto.isBackup(encrypted))
            val clear = MemoryBackup.openBytes(encrypted, pass)
            val payload = MemoryBackupManifest.read(clear, encrypted = true)
            assertFalse(clear.contains("DO_NOT_EXPORT_SYNTHETIC_TASK"))
            assertFalse(payload.has("tasks"))
            assertFalse(payload.has("execution"))
            assertEquals(4, payload.getJSONObject("manifest").getJSONObject("sections").length())
            assertEquals(listOf(name), destination.list()!!.toList())

            val targetTasks = File(target.filesDir, taskPath)
            val corrupt = File(destination, "corrupt.eagle")
            corrupt.writeBytes(encrypted.copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() })
            assertTrue(runCatching { MemoryBackup.restore(target, Uri.fromFile(corrupt), pass) }.isFailure)
            assertTrue(runCatching { MemoryBackup.restore(target, Uri.fromFile(backup), "wrong-passphrase".toCharArray()) }.isFailure)
            assertFalse(File(target.filesDir, "deepmemory/facts.json").exists())
            assertFalse(targetTasks.exists())

            // Authenticate a tampered package too: its invalid manifest/section list—not its password—must reject it.
            val extra = JSONObject(clear).put("tasks", JSONArray().put("DO_NOT_RESTORE_SYNTHETIC_TASK"))
            val salt = MemoryCrypto.newSalt()
            val extraFile = File(destination, "unauthorized-section.eagle")
            extraFile.writeBytes(MemoryBackup.seal(MemoryCrypto.passphraseKey(pass, salt), salt, extra.toString()))
            assertTrue(runCatching { MemoryBackup.restore(target, Uri.fromFile(extraFile), pass) }.isFailure)
            assertFalse(targetTasks.exists())

            assertTrue(MemoryBackup.restore(target, Uri.fromFile(backup), pass).contains("facts: 2, summaries: 1, conversations: 1, projects: 1"))
            DeepMemory.reopen()
            assertEquals(confirmedFacts, DeepMemory.facts(target).all(includeTrashed = true))
            assertEquals(listOf(session), ChatHistoryManager.loadSessions(target))
            assertEquals("Synthetic summary", DeepMemory.summaries(target).get(session.id)?.text)
            assertEquals(snapshotProjects, ProjectTools.store(target).all())
            assertFalse(targetTasks.exists())
            assertFalse(File(target.filesDir, "sovereign_memory.json").exists())

            assertTrue(targetTasks.parentFile!!.mkdirs())
            val unrelated = byteArrayOf(1, 3, 2, 4)
            targetTasks.writeBytes(unrelated)
            val affected = listOf("deepmemory/facts.json", "deepmemory/summaries.json", "chat_sessions.json", "projects.json")
                .map { File(target.filesDir, it) }
            val committed = affected.map { it.readBytes() }
            assertTrue(MemoryBackup.restore(target, Uri.fromFile(backup), pass).contains("facts: 0, summaries: 0, conversations: 0, projects: 0"))
            affected.zip(committed).forEach { (stored, exact) -> assertArrayEquals(exact, stored.readBytes()) }
            assertArrayEquals(unrelated, targetTasks.readBytes())
            assertArrayEquals(encrypted, backup.readBytes())
        } finally {
            sourcePrefs.edit().clear().commit()
            DeepMemory.reopen()
            testRoot.deleteRecursively()
            pass.fill('\u0000')
        }
    }

    private fun profile(android: Context, path: File): Context = object : ContextWrapper(android) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = path.also { it.mkdirs() }
        override fun getSharedPreferences(name: String, mode: Int) =
            super.getSharedPreferences("${path.parentFile!!.name}-${path.name}-$name", mode)
    }

    private fun testDirectory(folder: File) = object : MemoryBackupGeneration.Directory {
        override fun documents() = folder.listFiles()!!.map { MemoryBackupGeneration.Document(it.name, it.name) }
        override fun create(name: String) = name.also { check(File(folder, it).createNewFile()) }
        override fun write(id: String, bytes: ByteArray) = File(folder, id).writeBytes(bytes)
        override fun read(id: String, limit: Int) = File(folder, id).inputStream().use { MemoryBackupGeneration.readBounded(it, limit) }
        override fun rename(id: String, name: String) = name.also { check(File(folder, id).renameTo(File(folder, it))) }
        override fun remove(id: String) { check(File(folder, id).delete()) }
    }
}
