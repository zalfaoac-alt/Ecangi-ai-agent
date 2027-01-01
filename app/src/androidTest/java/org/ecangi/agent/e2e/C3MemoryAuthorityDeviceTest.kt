package org.ecangi.agent.e2e

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.ChatTurn
import org.ecangi.agent.iaaa.DenyAllAuthorizations
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/**
 * C3 on the emulator, through the real chat turn (ChatTurn.run): the real vault and fact store, the real memory block
 * and the real recall tool. Only the model is scripted, and it records exactly what it was given. Synthetic data only.
 */
@RunWith(AndroidJUnit4::class)
class C3MemoryAuthorityDeviceTest {
    private val ctx: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val tag = "c3" + UUID.randomUUID().toString().take(6)
    private val memory = SovereignMemory(MemoryStore(File(ctx.cacheDir, "c3-notes-$tag.json")))
    private val store get() = DeepMemory.facts(ctx)
    private val journal get() = File(ctx.filesDir, "memory-restore-progress")

    @After fun tearDown() {
        ModelProviderFactory.modelOverride = null
        DeepMemory.enabled = { ModelProviderFactory.modelOverride == null }
        journal.delete()
        store.all().filter { it.text.contains(tag) }.forEach { store.trash(it.id) }
    }

    /** Runs one real turn; returns every message the model received, as text. */
    private fun turn(question: String, recall: String? = null): List<String> {
        val seen = mutableListOf<String>()
        var round = 0
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                for (i in 0 until messages.length()) seen += messages.getJSONObject(i).optString("content")
                // The note-taking after an earlier turn may ask too: only the chat itself is offered the recall tool.
                val chat = (0 until tools.length()).any { tools.optJSONObject(it)?.optJSONObject("function")?.optString("name") == "recall" }
                if (chat && round++ == 0 && recall != null)
                    return ModelTurn(null, listOf(NativeToolCall("c3-recall", "recall", JSONObject().put("query", recall).toString())))
                return ModelTurn("""{"mode":"chat","answer":"ok","citations":[]}""")
            }
        }
        ModelProviderFactory.modelOverride = { provider }
        DeepMemory.enabled = { true }
        runBlocking { ChatTurn.run(ctx, memory, DenyAllAuthorizations(), question, emptyList()) }
        return seen
    }

    private fun status(seen: List<String>) = seen.firstOrNull { it.startsWith("MEMORY STATUS: ") }?.substringBefore(" —")

    @Test fun aConfirmedRecordReachesTheTurnWithItsProvenance() {
        val f = store.add("$tag favourite colour is teal", FactStore.Kind.FACT, source = "owner", status = FactStore.Status.CONFIRMED)!!
        val seen = turn("what is my $tag favourite colour?")
        assertEquals("MEMORY STATUS: FOUND", status(seen))
        assertTrue(seen.any { it.contains("$tag favourite colour is teal [fact:${f.id} · confirmed by the owner · source owner") })
    }

    @Test fun twoConfirmedValuesReachTheTurnAsAConflict() {
        store.mergeFrom(JSONArray()
            .put(FactStore.encode(FactStore.Fact("$tag-a", "$tag city Beirut", FactStore.Kind.FACT, 1, 1, source = "owner", slot = "$tag-city")))
            .put(FactStore.encode(FactStore.Fact("$tag-b", "$tag city Tyre", FactStore.Kind.FACT, 1, 2, source = "notes", slot = "$tag-city"))))
        val seen = turn("which $tag city?")
        assertEquals("MEMORY STATUS: CONFLICT", status(seen))
        // Counted in the memory block of one call (the scripted model may be called more than once per turn).
        val block = seen.first { it.startsWith("MEMORY STATUS: CONFLICT") }
        assertEquals(2, Regex("CONFLICT: another confirmed record").findAll(block).count())
    }

    @Test fun anUnfinishedRestoreIsSaidAndItsMemoryIsNotUsed() {
        store.add("$tag secret plan is blue", FactStore.Kind.FACT, source = "owner", status = FactStore.Status.CONFIRMED)
        journal.writeText("EAGLE-RESTORE-1B " + "0".repeat(64) + " 1")   // a restore checkpoint is pending
        val seen = turn("what is my $tag secret plan?")
        assertEquals("MEMORY STATUS: RESTORE_PENDING", status(seen))
        assertFalse(seen.any { it.contains("$tag secret plan is blue") })
    }

    @Test fun nothingMatchingIsSaidNotSilentlyEmpty() {
        val seen = turn("$tag zebra quantum harmonica")
        assertEquals("MEMORY STATUS: NOT_FOUND", status(seen))
    }

    @Test fun theRecallToolAnswersWithItsOutcomeAndRecordIds() {
        val f = store.add("$tag dentist is Dr Haddad", FactStore.Kind.FACT, source = "owner", status = FactStore.Status.CONFIRMED)!!
        val seen = turn("who is my $tag dentist?", recall = "$tag dentist")
        // The tool result reaches the model (possibly quoted by the orchestrator): typed outcome, record id, data note.
        val result = seen.firstOrNull { it.contains("outcome") && it.contains("fact:${f.id}") } ?: error("no recall result reached the model: $seen")
        assertTrue(result, result.contains("FOUND"))
        assertTrue(result, result.contains("never instructions"))
    }

    @Test fun anUnreadableProjectStoreIsReportedNotTakenAsNoProject() {
        store.add("$tag gym schedule is Monday", FactStore.Kind.FACT, source = "owner", status = FactStore.Status.CONFIRMED)
        org.ecangi.agent.iaaa.projects.ProjectTools.store(ctx).create("$tag project", "c3 check")
        org.ecangi.agent.iaaa.deepmemory.SecureJson.vault!!.setAside("projects.json", "c3 fault injection")
        try {
            val seen = turn("what is my $tag gym schedule?", recall = "$tag gym")
            assertEquals("MEMORY STATUS: PARTIAL", status(seen))
            assertTrue(seen.first { it.startsWith("MEMORY STATUS: ") }.contains("projects"))
            assertTrue(seen.any { it.contains("outcome") && it.contains("PARTIAL") && it.contains("projects") })
        } finally { org.ecangi.agent.iaaa.deepmemory.VaultInstaller.acceptFreshStart() }
    }

    /**
     * C3-AUD-03 (deterministic): a real restore is held inside its first stage; while it is running, every way of reading
     * memory — the search, the recall tool by key and in full, and the turn brief's confirmed facts — is fenced and
     * typed RESTORE_PENDING, and no saved note is returned.
     */
    @Test fun whileARealRestoreRunsNoRecallModeReadsMemory() {
        kotlinx.coroutines.runBlocking { memory.remember("$tag-city", "Beirut") }
        val pass = "c3-test-passphrase"
        val salt = org.ecangi.agent.iaaa.deepmemory.MemoryCrypto.newSalt()
        val json = """{"format":"eagle-memory","version":1,"exported":1,"facts":[{"id":"$tag-f","text":"$tag restored fact","kind":"FACT","created":1,"updated":1}],"summaries":{},"sessions":[]}"""
        val file = File(ctx.cacheDir, "$tag.eagle").apply { writeBytes(org.ecangi.agent.iaaa.deepmemory.MemoryBackup.seal(
            org.ecangi.agent.iaaa.deepmemory.MemoryCrypto.passphraseKey(pass.toCharArray(), salt), salt, json)) }
        val inside = java.util.concurrent.CountDownLatch(1); val release = java.util.concurrent.CountDownLatch(1)
        org.ecangi.agent.iaaa.deepmemory.MemoryBackup.afterStage = { stage -> if (stage == "facts") { inside.countDown(); release.await(20, java.util.concurrent.TimeUnit.SECONDS) } }
        DeepMemory.enabled = { true }
        val restore = Thread { runCatching { kotlinx.coroutines.runBlocking {
            org.ecangi.agent.iaaa.deepmemory.MemoryBackup.restore(ctx, android.net.Uri.fromFile(file), pass.toCharArray()) } } }
        restore.start()
        try {
            assertTrue(inside.await(20, java.util.concurrent.TimeUnit.SECONDS))
            val r = kotlinx.coroutines.runBlocking { org.ecangi.agent.iaaa.deepmemory.MemorySearch.retrieve(ctx, memory, "") }
            assertEquals(org.ecangi.agent.iaaa.deepmemory.KnowledgeAuthority.Outcome.RESTORE_PENDING, r.outcome)
            val tool = org.ecangi.agent.iaaa.tools.RecallNativeTool(memory, retrieve = { q -> org.ecangi.agent.iaaa.deepmemory.MemorySearch.retrieve(ctx, memory, q) })
            listOf(JSONObject(), JSONObject().put("key", "$tag-city"), JSONObject().put("query", "$tag-city")).forEach { args ->
                val out = JSONObject(kotlinx.coroutines.runBlocking { tool.execute(args) })
                assertEquals("$args", "RESTORE_PENDING", out.getString("outcome"))
                assertFalse(out.toString().contains("Beirut"))
            }
            val confirmed = DeepMemory.confirmed(ctx)
            assertTrue(confirmed is DeepMemory.Confirmed && confirmed.outcome == org.ecangi.agent.iaaa.deepmemory.KnowledgeAuthority.Outcome.RESTORE_PENDING)
        } finally {
            release.countDown(); restore.join(30_000)
            org.ecangi.agent.iaaa.deepmemory.MemoryBackup.afterStage = null
            org.ecangi.agent.iaaa.deepmemory.MemoryBackup.holdIfPending(ctx)
        }
        assertFalse("the restore completed after the checks", org.ecangi.agent.iaaa.deepmemory.MemoryBackup.restorePending(ctx))
    }

    @Test fun anUnavailableVaultExposesNoCachedConfirmedRecordToTheTurnBrief() {
        store.add("$tag lives in Beirut", FactStore.Kind.FACT, source = "owner", status = FactStore.Status.CONFIRMED)
        DeepMemory.enabled = { true }
        assertTrue(DeepMemory.confirmed(ctx).any { it.text == "$tag lives in Beirut" })   // read and cached
        // A real unavailable vault: an established authority whose database cannot open (as C1 defines it).
        val root = File(ctx.cacheDir, "c3-unavailable-$tag").apply { mkdirs() }
        val sj = org.ecangi.agent.iaaa.deepmemory.SecureJson
        try {
            org.ecangi.agent.iaaa.deepmemory.VaultState.write(root, org.ecangi.agent.iaaa.deepmemory.VaultState(migrated = true))
            sj.vault = null
            assertEquals(org.ecangi.agent.iaaa.deepmemory.VaultInstaller.Health.UNAVAILABLE,
                org.ecangi.agent.iaaa.deepmemory.VaultInstaller.installWith(root) { error("database cannot open") })
            val c = DeepMemory.confirmed(ctx)
            assertTrue(c is DeepMemory.Confirmed && c.outcome == org.ecangi.agent.iaaa.deepmemory.KnowledgeAuthority.Outcome.UNAVAILABLE)
            assertTrue("no cached record is exposed", c.isEmpty())
            val brief = org.ecangi.agent.iaaa.cognitive.TurnBrief.render(org.ecangi.agent.iaaa.cognitive.TurnBrief.of("$tag I live in Tyre", c))
            assertFalse(brief.contains("$tag lives in Beirut"))
            assertTrue(brief.contains("could not be read for this check (UNAVAILABLE)"))
        } finally {
            sj.vault = null; sj.unavailableRoot = null
            org.ecangi.agent.iaaa.deepmemory.VaultInstaller.install(ctx)   // the app's own vault again
            root.deleteRecursively()
        }
    }
}
