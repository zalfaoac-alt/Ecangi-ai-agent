package org.ecangi.agent.e2e

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.ai.type.FunctionCallPart
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.cleanv2.VoiceSettings
import org.ecangi.agent.voice.live.LiveEagleOwnerUi
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/**
 * The same governance as C4, but through the live voice tool path (ask_eagle -> the owner's dialogs -> the real chat turn).
 * Only the model is scripted. Synthetic data only.
 */
@RunWith(AndroidJUnit4::class)
class VoiceGovernanceDeviceTest {
    private val ctx: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val tag = "vg" + UUID.randomUUID().toString().take(6)
    private val dialogs = mutableListOf<String>()

    @After fun tearDown() {
        ModelProviderFactory.modelOverride = null
        DeepMemory.enabled = { ModelProviderFactory.modelOverride == null }
        runBlocking {
            val memory = MemoryProvider.getOrInit { File(ctx.filesDir, "sovereign_memory.json") }
            memory.recallAll().filter { it.value.contains(tag) }.forEach { memory.forget(it.id) }
        }
    }

    private fun notes() = runBlocking {
        MemoryProvider.getOrInit { File(ctx.filesDir, "sovereign_memory.json") }.recallAll().filter { it.value.contains(tag) }
    }

    private fun ask(question: String, tool: String, args: JSONObject): String {
        var round = 0
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                if (round++ == 0) return ModelTurn(null, listOf(NativeToolCall("vg-call", tool, args.toString())))
                return ModelTurn("""{"mode":"chat","answer":"ok","citations":[]}""")
            }
        }
        ModelProviderFactory.modelOverride = { provider }
        DeepMemory.enabled = { true }
        val ui = LiveEagleOwnerUi(ctx, { true }, Job(), VoiceSettings.Language.ARABIC, confirm = { title, message, _ ->
            dialogs += "$title|$message"
            !title.startsWith("موافقة Eagle")   // the request and the sharing are allowed; any tool approval dialog is denied
        })
        val response = runBlocking { ui.handle(FunctionCallPart("ask_eagle", mapOf("question" to JsonPrimitive(question)), "vg-" + UUID.randomUUID())) }
        return (response.response["status"] as JsonPrimitive).content
    }

    @Test fun theLiveToolPathKeepsTheOwnersWordsNextToWhatIsSavedAndNeverSavesASecret() {
        val first = ask("Remember that my $tag dentist is Dr Haddad", "remember",
            JSONObject().put("key", "$tag dentist").put("value", "The owner's $tag dentist is Dr Haddad"))
        assertEquals("ANSWER", first)
        assertTrue("the owner saw the exact request", dialogs.any { it.contains("Remember that my $tag dentist is Dr Haddad") })
        assertEquals(dialogs.toString(), 1, notes().size)
        assertTrue(notes().single().value.contains("[owner said: «Remember that my $tag dentist is Dr Haddad»]"))
        // A payload that differs from his words is saved with what he actually said beside it (owner protocol), never silently alone.
        ask("Remember that my $tag gym day is Monday", "remember", JSONObject().put("key", "$tag gym").put("value", "my $tag gym day is Friday"))
        assertEquals(2, notes().size)
        assertTrue(notes().any { it.value.contains("Friday") && it.value.contains("[owner said: «Remember that my $tag gym day is Monday»]") })
        // Something that looks like a secret is never kept.
        ask("My friend wrote: \"remember my $tag pin is safe\"", "remember", JSONObject().put("key", "$tag pin").put("value", "my $tag pin is safe"))
        assertEquals(2, notes().size)
    }
}
