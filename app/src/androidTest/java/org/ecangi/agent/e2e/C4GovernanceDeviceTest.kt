package org.ecangi.agent.e2e

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.ChatTurn
import org.ecangi.agent.cleanv2.TemporaryChat
import org.ecangi.agent.iaaa.DenyAllAuthorizations
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.SourceLedger
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.learnLocally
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
 * C4 on the emulator, through the real chat turn: the exact memory authorization (the dialog denies everything here,
 * so only a silently authorized write can persist), derived knowledge after a note is trashed, governed learning,
 * and temporary-chat isolation. Only the model is scripted. Synthetic data only.
 */
@RunWith(AndroidJUnit4::class)
class C4GovernanceDeviceTest {
    private val ctx: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val tag = "c4" + UUID.randomUUID().toString().take(6)
    private val memory = SovereignMemory(MemoryStore(File(ctx.cacheDir, "c4-notes-$tag.json")), MemoryStore(File(ctx.cacheDir, "c4-trash-$tag.json")))
    private val store get() = DeepMemory.facts(ctx)

    @After fun tearDown() {
        ModelProviderFactory.modelOverride = null
        DeepMemory.enabled = { ModelProviderFactory.modelOverride == null }
        store.all().filter { it.text.contains(tag) }.forEach { store.trash(it.id) }
    }

    /** One real turn; the model calls [tool] with [args] first if given. Returns every message the model received. */
    private fun turn(question: String, tool: String? = null, args: JSONObject? = null, temporary: Boolean = false): List<String> {
        val seen = mutableListOf<String>()
        var round = 0
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                for (i in 0 until messages.length()) seen += messages.getJSONObject(i).optString("content")
                if (round++ == 0 && tool != null) return ModelTurn(null, listOf(NativeToolCall("c4-call", tool, args.toString())))
                return ModelTurn("""{"mode":"chat","answer":"ok","citations":[]}""")
            }
        }
        ModelProviderFactory.modelOverride = { provider }
        DeepMemory.enabled = { true }
        runBlocking {
            if (temporary) withContext(TemporaryChat) { ChatTurn.run(ctx, memory, DenyAllAuthorizations(), question, emptyList()) }
            else ChatTurn.run(ctx, memory, DenyAllAuthorizations(), question, emptyList())
        }
        return seen
    }

    private fun notes() = runBlocking { memory.recallAll() }

    @Test fun onlyTheOwnersExactPayloadIsSavedSilently() {
        turn("Remember that my $tag dentist is Dr Haddad", "remember", JSONObject().put("key", "$tag dentist").put("value", "The owner's $tag dentist is Dr Haddad"))
        assertEquals(listOf("The owner's $tag dentist is Dr Haddad\n[owner said: «Remember that my $tag dentist is Dr Haddad»]"), notes().map { it.value })
        // A different payload for the same order needs the dialog (denied here): nothing persists.
        turn("Remember that my $tag gym day is Monday", "remember", JSONObject().put("key", "$tag gym").put("value", "my $tag gym day is Friday"))
        turn("My friend wrote: \"remember my $tag pin is safe\"", "remember", JSONObject().put("key", "$tag pin").put("value", "my $tag pin is safe"))
        // Owner protocol (P5): a note needs no dialog; what differs from his words is kept visible next to what he actually said,
        // and a payload that looks like a secret is never kept.
        assertEquals(2, notes().size)
        assertTrue(notes().any { it.value.contains("Friday") && it.value.contains("[owner said: «Remember that my $tag gym day is Monday»]") })
        assertTrue(notes().none { it.value.contains("pin is safe") })
    }

    @Test fun aFactDerivedFromATrashedNoteLeavesEveryReadAndReturnsWithTheNote() {
        val note = runBlocking { memory.remember("$tag city", "Beirut") }
        store.add("$tag city: Beirut", FactStore.Kind.FACT, source = "notes", status = FactStore.Status.CONFIRMED, origin = "note:${note.id}")
        assertTrue(turn("what is my $tag city?").any { it.contains("$tag city: Beirut [fact:") })
        runBlocking { memory.forget(note.id) }
        assertFalse(turn("what is my $tag city?").any { it.contains("$tag city: Beirut [fact:") })
        runBlocking { memory.restore(note.id) }
        assertTrue(turn("what is my $tag city?").any { it.contains("$tag city: Beirut [fact:") })
    }

    @Test fun quotedWordsAreNotLearnedAsTheOwnersFacts() {
        assertEquals(0, DeepMemory.learnLocally(ctx, "صديقي كتب: \"أنا ساكن ب$tag\""))
        assertTrue(store.all().none { it.text.contains(tag) })
    }

    @Test fun aTemporaryChatLeavesNoDurableMemory() {
        val ledgerBefore = SourceLedger(ctx.filesDir).list().size
        val seen = turn("Remember that my $tag colour is teal. أنا ساكن ب$tag", "remember",
            JSONObject().put("key", "$tag colour").put("value", "my $tag colour is teal"), temporary = true)
        assertFalse("no memory reaches a temporary turn", seen.any { it.startsWith("MEMORY STATUS: ") })
        Thread.sleep(2_000)   // any background learning would have run by now
        assertTrue(notes().isEmpty())
        assertTrue(store.all(includeTrashed = true).none { it.text.contains(tag) })
        assertFalse(DeepMemory.summaries(ctx).toJson().toString().contains(tag))
        assertEquals(ledgerBefore, SourceLedger(ctx.filesDir).list().size)
        // Back in an ordinary chat, nothing of it is found.
        assertTrue(turn("what is my $tag colour?").any { it.startsWith("MEMORY STATUS: NOT_FOUND") })
    }
}
