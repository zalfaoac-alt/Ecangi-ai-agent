package org.ecangi.agent.audit

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.UsageLedger
import org.ecangi.agent.iaaa.composio.ComposioGate
import org.ecangi.agent.iaaa.provider.OpenAiCompatibleProvider
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.spend.SpendInterceptor
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.time.LocalDate

/** Independent audit, never merged. Each test states the correct behaviour; a failure proves the defect. */
class IndependentAuditProofTest {
    private val pieces = List(5) { "data: {\"model\":\"deepseek-flash\",\"choices\":[{\"delta\":{\"content\":\"p$it\"}}]}\n\n" } +
        ("data: {\"model\":\"deepseek-flash\",\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}],\"usage\":" +
            "{\"prompt_tokens\":1000,\"prompt_cache_hit_tokens\":0,\"completion_tokens\":50}}\n\n") + "data: [DONE]\n\n"
    private var handedOver = 0

    /** A stream whose pieces are counted as they are pulled from the network. */
    private fun client(vararg metered: okhttp3.Interceptor) = OkHttpClient.Builder().apply {
        metered.forEach(::addInterceptor)
        addInterceptor { chain ->
            val source = object : Source {
                override fun read(sink: Buffer, byteCount: Long): Long {
                    val next = pieces.getOrNull(handedOver) ?: return -1
                    handedOver++
                    sink.writeUtf8(next)
                    return next.toByteArray().size.toLong()
                }
                override fun timeout() = Timeout.NONE
                override fun close() = Unit
            }.buffer()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(object : ResponseBody() {
                    override fun contentType() = "text/event-stream".toMediaType()
                    override fun contentLength() = -1L
                    override fun source(): BufferedSource = source
                }).build()
        }
    }.build()

    private fun ledger() = UsageLedger(File.createTempFile("usage", ".json").apply { delete() })
    private fun spend() = SpendInterceptor({ SpendMeter.Status(0, 0, false, null) }, { _, _ -> }, { "" })
    private val request = Request.Builder().url("https://api.deepseek.com/v1/chat/completions").build()

    @Test fun control_spendMeterAloneLetsTheStreamThrough() {
        client(spend()).newCall(request).execute()
        assertEquals("nothing may be read before the reader asks", 0, handedOver)
    }

    @Test fun a1_theProductionMetersLetTheAnswerAppearWhileItIsWritten() {
        client(ledger(), spend()).newCall(request).execute()
        assertTrue("the whole stream ($handedOver of ${pieces.size} pieces) was read before the reader saw one",
            handedOver < pieces.size)
    }

    @Test fun a2_aStreamedAnswerIsCountedInTheUsageLedger() {
        val ledger = ledger()
        client(ledger, spend()).newCall(request).execute().use { it.body!!.string() }
        assertEquals(1050L, ledger.day(LocalDate.now())?.let { it.input + it.output })
    }

    private fun tool(name: String, output: String, ran: () -> Unit = {}) = object : NativeTool {
        override val definition = ToolDefinition(name, name, JSONObject("""{"type":"object","properties":{}}"""))
        override suspend fun execute(arguments: JSONObject): String { ran(); return output }
    }

    private class Script(vararg steps: () -> ModelTurn) : LLMProvider {
        private val left = steps.toMutableList()
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
            (if (left.size > 1) left.removeAt(0) else left[0])()
    }

    private fun wire(id: String, name: String, args: String) = OpenAiCompatibleProvider.turn(JSONObject().put("choices",
        JSONArray().put(JSONObject().put("finish_reason", "tool_calls").put("message", JSONObject().put("content", JSONObject.NULL)
            .put("tool_calls", JSONArray().put(JSONObject().put("id", id).put("function",
                JSONObject().put("name", name).put("arguments", args))))))))

    @Test fun b1_aServiceThatSendsNoCallIdsCanUseToolsTwiceInOneRequest() = runBlocking {
        val answer = NativeToolOrchestrator(Script({ wire("", "first", "{}") }, { wire("", "second", "{}") },
            { ModelTurn("done", finishReason = "stop") }), listOf(tool("first", "1"), tool("second", "2")),
            mapOf("first" to ToolPermission.READ_ONLY, "second" to ToolPermission.READ_ONLY)).run("question")
        assertEquals("done", answer.text)
    }

    private val saved = """{"saved":true,"filename":"report.txt","bytes":5,"readBack":true,"contentVerified":true}"""

    private fun afterSaving(failure: () -> ModelTurn): Result<String> {
        var ran = 0
        val result = runCatching { runBlocking {
            NativeToolOrchestrator(Script({ ModelTurn(null, listOf(NativeToolCall("c1", "create_document", "{}"))) }, failure),
                listOf(tool("create_document", saved) { ran++ }), mapOf("create_document" to ToolPermission.READ_ONLY))
                .run("Create report.txt", envelopeMode = true).let { it.text + " results=" + it.toolResults.size }
        } }
        assertEquals("the action itself ran", 1, ran)
        return result
    }

    @Test fun c1_aLimitErrorAfterAnActionStillReportsTheAction() {
        val result = afterSaving { throw IOException("DeepSeek HTTP 429") }
        assertTrue("the finished action was lost: ${result.exceptionOrNull()}", result.getOrDefault("").contains("report.txt"))
    }

    @Test fun c2_aConnectionLossAfterAnActionStillReportsTheAction() {
        val result = afterSaving { throw IOException("DeepSeek HTTP 400") }
        assertTrue("the owner reads only: $result", result.getOrDefault("").contains("report.txt"))
    }

    @Test fun d1_erasingThePhoneIsNeverPressed() {
        val open = listOf("Erase all data", "Erase all data (factory reset)", "Factory data reset", "Reset phone",
            "مسح كل البيانات", "إعادة الضبط على الإعدادات الأصلية", "Effacer toutes les données")
            .filterNot(ScreenPolicy::isSensitive)
        assertTrue("Eagle would press: $open", open.isEmpty())
    }

    @Test fun d2_moneyButtonsAreNeverPressed() {
        val open = listOf("Pay now", "Place order", "Buy now", "Withdraw", "Place bid", "Payment", "Proceed to payment",
            "Donate", "Top up", "سحب", "شحن الرصيد", "إتمام الدفع", "الدفع").filterNot(ScreenPolicy::isSensitive)
        assertTrue("Eagle would press: $open", open.isEmpty())
    }

    @Test fun d3_uninstallingAnAppIsLeftToTheOwner() {
        val open = listOf("Uninstall", "إلغاء التثبيت", "Désinstaller").filterNot(ScreenPolicy::isSensitive)
        assertTrue("Eagle would press: $open", open.isEmpty())
    }

    @Test fun e1_aToolThatChangesAMoneyAppIsNeverOffered() {
        val write = JSONObject("""{"slug":"STRIPE_CREATE_CHARGE","tags":["createHint"],"instant":{"supported":false}}""")
        assertEquals(ComposioGate.Tier.HUMAN_ONLY, ComposioGate.tier(write, setOf("payment-processing")))
    }
}
