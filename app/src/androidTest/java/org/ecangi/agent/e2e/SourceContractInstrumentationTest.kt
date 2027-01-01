package org.ecangi.agent.e2e

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.ecangi.agent.iaaa.DeepSeekNativeProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.ReadWebPageNativeTool
import org.ecangi.agent.iaaa.SafePublicPageFetcher
import org.ecangi.agent.iaaa.SourceLedger
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.InetAddress

@RunWith(AndroidJUnit4::class)
class SourceContractInstrumentationTest : InstrumentationBase() {
    @Test fun factoryWithoutOverridesRetainsBothRealProductionImplementations() {
        ModelProviderFactory.modelOverride = null
        ModelProviderFactory.readWebToolOverride = null
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val provider = ModelProviderFactory.create(app)  // real DeepSeek, with Gemini only as the backup around it
        assertTrue(provider is org.ecangi.agent.iaaa.GeminiFallbackProvider &&
            (provider as org.ecangi.agent.iaaa.GeminiFallbackProvider).primary is DeepSeekNativeProvider)
        assertTrue(ModelProviderFactory.createReadWebTool(SourceLedger(app.filesDir)) is ReadWebPageNativeTool)
        EmulatorEvidence.capture("01_default_production_factory_no_override")
    }

    @Test fun fakeReaderMatchesRealReaderJsonFieldNamesAndSequenceOffline() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val fakeDir = File(context.cacheDir, "fake-page-test-${System.nanoTime()}").apply { mkdirs() }
        val realDir = File(context.cacheDir, "real-page-test-${System.nanoTime()}").apply { mkdirs() }
        val fakeTool = FakeReadWebTool(SourceLedger(fakeDir))
        val fakeOutput = fakeTool.execute(JSONObject().put("url", FakeReadWebTool.URL_A))
        EmulatorEvidence.capture("01_fake_tool_local_ledger_recorded")
        val responseClient = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK")
                .body("<html><body>${FakeReadWebTool.TEXT_A}</body></html>"
                    .toResponseBody("text/html; charset=utf-8".toMediaType()))
                .build()
        }.build()
        // Numeric public address + local interceptor: no DNS lookup or internet connection.
        val fetcher = SafePublicPageFetcher(responseClient, resolver = {
            listOf(InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8)))
        })
        val realTool = ReadWebPageNativeTool(SourceLedger(realDir), fetcher)
        val realOutput = realTool.execute(JSONObject().put("url", FakeReadWebTool.URL_A))
        val keyPattern = Regex("\\\"(url|success|httpCode|failureReason|contentLength|truncated|extractor|sourceId|text|verification)\\\"\\s*:")
        fun orderedKeys(raw: String) = keyPattern.findAll(raw).map { it.groupValues[1] }.toList()
        assertEquals(FakeReadWebTool.OUTPUT_KEYS, orderedKeys(realOutput))
        assertEquals(orderedKeys(realOutput), orderedKeys(fakeOutput))
        assertEquals(JSONObject(realOutput).keys().asSequence().toSet(), JSONObject(fakeOutput).keys().asSequence().toSet())
        assertTrue(JSONObject(fakeOutput).getString("sourceId").isNotBlank())
        assertEquals(1, SourceLedger(fakeDir).list().size)
        EmulatorEvidence.capture("02_ordered_fields_match_real_reader")
    }
}
