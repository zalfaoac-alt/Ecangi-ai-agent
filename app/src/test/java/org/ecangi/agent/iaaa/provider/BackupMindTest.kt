package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.ecangi.agent.iaaa.overnight.OvernightAuthorization
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Night work through his own model keeps every rule it has with DeepSeek. */
class BackupMindTest {
    private val model = checkNotNull(BackupModel.of("One", "https://a.example/v1", "m", "1", "1"))
    private val mind = BackupMind(model, "k")
    private var current = mind.id
    private var status = SpendMeter.Status(0, 0, false, 1_000_000)
    private val unknown = mutableListOf<String>()
    private val auth = OvernightAuthorization({ mind.id }, { current }, { status }, { true }, mind.prices)
    private var sent = 0

    private fun call(model: BackupModel = this.model, reply: String = USED): Result<String?> = runBlocking {
        val http = OkHttpClient.Builder().addInterceptor(auth.responseGuard { unknown += it })
            .addInterceptor(auth.wireGuard { unknown += it }).addInterceptor { chain ->
                sent++
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("x")
                    .body(reply.toResponseBody()).build()
            }.build()
        val meter = object : ModelMeter {
            override fun before() = Unit
            override fun after(micros: Long?) = Unit
        }
        runCatching { auth.model(OpenAiCompatibleProvider(model, "k", meter, http))
            .complete(JSONArray(), JSONArray(), "none").content }
    }

    @Test fun theApprovedModelWorksAtNight() {
        assertEquals("ok", call().getOrThrow())
        assertTrue(unknown.isEmpty())
    }

    @Test fun anotherModelKeyOrBudgetSendsNothing() {
        assertTrue(call(model.copy(model = "other")).exceptionOrNull() is OvernightAuthorization.Refused)
        current = BackupMind(model, "new-key").id
        assertTrue(call().exceptionOrNull() is OvernightAuthorization.Refused)
        current = mind.id
        status = status.copy(unknownMonth = true)   // a budget he set must be checkable
        assertTrue(call().exceptionOrNull() is OvernightAuthorization.Refused)
        status = SpendMeter.Status(0, 1_000_000, false, 1_000_000)
        assertTrue(call().exceptionOrNull() is SpendMeter.BudgetReached)
        assertEquals(0, sent)
    }

    @Test fun withNoBudgetSetTheNightDoesNotUseHisPaidMind() {
        status = SpendMeter.Status(0, 0, false, null)
        assertTrue(call().exceptionOrNull() is SpendMeter.BudgetReached)
    }

    @Test fun aReplyWithoutTokenCountsStopsLaterCallsAsUnknownCost() {
        call(reply = """{"choices":[{"message":{"content":"ok"}}]}""")
        assertEquals(listOf(mind.id), unknown)
    }

    private companion object {
        const val USED = """{"choices":[{"message":{"content":"ok"}}],"usage":{"prompt_tokens":1,
            "completion_tokens":1}}"""
    }
}
