package org.ecangi.agent.e2e

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.DataErasure
import org.ecangi.agent.cleanv2.ReadableCopy
import org.ecangi.agent.cleanv2.Retention
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.SourceLedger
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import javax.crypto.KeyGenerator

/** PRC-13, 14, 15 on a phone, in a folder of their own: emptying the trash in time, the readable copy, and deleting for good. */
@RunWith(AndroidJUnit4::class)
class PrivacyDeviceTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val name = "privacy-test-" + UUID.randomUUID()
    private val root = File(app.noBackupFilesDir, name)
    private val own = object : ContextWrapper(app) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getNoBackupFilesDir() = File(root, "private").apply { mkdirs() }
        override fun getDatabasePath(database: String) = File(root, database)
        override fun getSharedPreferences(preferences: String, mode: Int) = app.getSharedPreferences("$name-$preferences", mode)
    }
    private val day = 86_400_000L

    private val before = DeviceKey.override

    @Before fun fresh() {
        root.mkdirs()
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        DeviceKey.override = { key }
        MemoryProvider.resetForTests()
    }

    @After fun clean() {
        DeviceKey.override = before
        MemoryProvider.resetForTests()
        root.deleteRecursively()
        File(app.dataDir, "shared_prefs").listFiles().orEmpty().filter { it.name.startsWith(name) }
            .forEach { app.deleteSharedPreferences(it.nameWithoutExtension) }
    }

    /** A chat deleted for good never returns while Eagle is open, so no two of these tests may share an id. */
    private val a = "a-$name"
    private val b = "b-$name"

    private suspend fun chat(id: String, words: String = "words $id") = assertTrue(ChatHistoryManager.saveSessions(own,
        ChatHistoryManager.loadSessions(own) + ChatSession(id, "chat $id", listOf(ChatMessage("user", words, 5L)), 5L)))

    private suspend fun ids() = ChatHistoryManager.loadSessions(own).map { it.id }.toSet()

    @Test fun theTrashIsEmptiedAfterTheTimeHeChoseAndNotBefore() = runBlocking {
        chat(a); chat(b)
        ChatHistoryManager.setTrashed(own, ChatHistoryManager.loadSessions(own).first { it.id == a }, true)
        val now = System.currentTimeMillis()
        Retention.run(own, now)
        Retention.run(own, now + 999 * day)
        assertEquals("he chose no time", setOf(a, b), ids())
        Retention.set(own, 30)
        Retention.run(own, now + 29 * day)
        assertEquals(setOf(a, b), ids())
        Retention.run(own, now + 30 * day)
        assertEquals(setOf(b), ids())
    }

    @Test fun theReadableCopyHoldsWhatIsInEagle() = runBlocking {
        chat(a, "عندي سؤال عن العقد")
        DeepMemory.facts(own).add("يحب القهوة", FactStore.Kind.FACT)
        val out = ByteArrayOutputStream().also { ReadableCopy.write(ReadableCopy.gather(own), it) }
        val words = java.util.zip.ZipInputStream(out.toByteArray().inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.map { zip.readBytes().toString(Charsets.UTF_8) }.toList().joinToString("\n") }
        assertTrue("عندي سؤال عن العقد" in words)
        assertTrue("يحب القهوة" in words)
    }

    @Test fun eachKindOfDataGoesAloneAndForGood() = runBlocking {
        chat(a); chat(b)
        DeepMemory.facts(own).add("يحب القهوة", FactStore.Kind.FACT)
        SourceLedger(own.filesDir).mergeFrom(listOf(SourceLedger.Entry("a".repeat(64), "https://example.com/", 5L, 200, "b".repeat(64), 4)))
        assertEquals(1, DataErasure.count(own, DataErasure.Area.PAGES))
        File(own.filesDir, "documents/a.txt").apply { parentFile!!.mkdirs(); writeText("x") }
        assertEquals(2, DataErasure.count(own, DataErasure.Area.CHATS))
        assertTrue(DataErasure.erase(own, DataErasure.Area.CHATS))
        assertEquals(emptySet<String>(), ids())
        assertEquals("the memory is another choice", 1, DeepMemory.facts(own).all().size)
        assertTrue(DataErasure.erase(own, DataErasure.Area.PAGES))
        assertTrue(DataErasure.erase(own, DataErasure.Area.FILES))
        assertFalse(File(own.filesDir, "documents/a.txt").exists())
        assertEquals(1, DataErasure.count(own, DataErasure.Area.MEMORY))
        assertTrue(DataErasure.erase(own, DataErasure.Area.MEMORY))
        assertEquals(0, DeepMemory.facts(own).all().size)
        assertFalse("القهوة" in DeepMemory.facts(own).all(includeTrashed = true).toString())
    }
}
