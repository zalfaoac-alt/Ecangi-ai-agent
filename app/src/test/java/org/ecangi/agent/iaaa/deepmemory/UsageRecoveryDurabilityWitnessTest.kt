package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.UsageLedger
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset
import javax.crypto.spec.SecretKeySpec

/** Follow-up to G10. A read marked partial cannot become complete by a later write/export. */
class UsageRecoveryDurabilityWitnessTest {
    @get:Rule val tmp=TemporaryFolder()
    private val key=SecretKeySpec(ByteArray(32){81},"AES")
    private val day=LocalDate.parse("2026-12-09")
    private val count=UsageLedger.Day(1,10,4,5)
    private lateinit var vault:InMemoryVault
    private lateinit var file:File
    private fun ledger()=UsageLedger(file)
    private fun period()=ledger().measuredPeriod(day,ZoneOffset.UTC)
    @Before fun setup() {
        DeviceKey.resetForTests();DeviceKey.override={key}
        vault=InMemoryVault(tmp.root);SecureJson.vault=vault;SecureJson.vaultAuthority=true
        SecureJson.unavailableRoot=null;SecureJson.vaultDamaged=false;SecureJson.vaultForeign=false
        SecureJson.unresolved=emptySet();SecureJson.acknowledgedAt=0;SecureJson.restoring=false;SecureJson.restoreHeld=false
        SecureJson.recovered=null;SecureJson.setAside=null
        file=File(tmp.root,"usage.json")
    }
    @After fun cleanup() {
        SecureJson.vault=null;SecureJson.vaultAuthority=false;SecureJson.recovered=null;SecureJson.setAside=null
        DeviceKey.override=null;DeviceKey.resetForTests()
    }
    private fun row(d:UsageLedger.Day)=JSONObject().put("calls",d.calls).put("input",d.input).put("cached",d.cached)
        .put("output",d.output)
    private fun seed(d:UsageLedger.Day)=SecureJson.write(file,JSONObject().put(day.toString(),row(d)).toString())
    private fun broken() {
        seed(count);val old=vault.load("usage.json")!!.body
        seed(count.copy(calls=2,input=20,cached=8,output=10))
        val latest=vault.load("usage.json")!!.body.copyOf(20)
        vault.docs["usage.json"]=EagleVault.Row(latest,old)
        assertFalse(period().first.complete)
    }
    @Test fun additionAfterFallbackCannotForgetLostGenerationOnReopen() {
        broken()
        val result=runCatching{ledger().add(day,count)}
        SecureJson.recovered=null // not a durable accounting marker
        val now=period()
        if(result.isSuccess) {
            assertEquals(2L,now.first.day!!.calls)
            assertFalse("New healthy ciphertext must not certify lost usage",now.first.complete)
            assertTrue(now.second.partial)
        } else assertFalse("Refusal must not make old data complete",now.first.complete)
    }
    @Test fun portableExportOfOlderGenerationCannotCertifyCompleteCounts() {
        broken()
        val result=runCatching{ledger().exportDays()}
        if(result.isSuccess) {
            val exported=result.getOrThrow().getJSONObject(day.toString())
            assertTrue("Exported previous count must carry uncertainty",exported.optBoolean("partial"))
            val targetRoot=tmp.newFolder("destination")
            val target=InMemoryVault(targetRoot);SecureJson.vault=target
            val restored=UsageLedger(File(targetRoot,"usage.json"))
            restored.mergeDays(mapOf(day to UsageLedger.Day(exported.getLong("calls"),exported.getLong("input"),
                exported.getLong("cached"),exported.getLong("output"),exported.optBoolean("partial"))))
            assertFalse(restored.measuredPeriod(day,ZoneOffset.UTC).first.complete)
        } else assertFalse(period().first.complete)
    }
    @Test fun validAdditionCannotLaunderInvalidHistoricalSameDayCacheCount() {
        seed(UsageLedger.Day(1,2,5,1));assertFalse(period().first.complete)
        val result=runCatching{ledger().add(day,count)}
        if(result.isSuccess) {
            val now=period()
            assertEquals(2L,now.first.day!!.calls)
            assertFalse("Invalid historic row cannot be certified just because sum looks valid",now.first.complete)
            assertTrue(now.second.partial)
        } else assertFalse(period().first.complete)
    }
    @Test fun unrelatedGlobalRecoverySignalDoesNotMarkHealthyUsagePartial() {
        seed(count);SecureJson.recovered="projects.json"
        assertTrue(period().first.complete);assertFalse(period().second.partial)
        assertFalse(ledger().exportDays().getJSONObject(day.toString()).optBoolean("partial"))
    }
    @Test fun separateDayAndMonthReadRetainScopedFallbackUncertainty() {
        broken();SecureJson.recovered=null
        assertFalse(ledger().measuredDay(day,ZoneOffset.UTC).complete)
        assertTrue(ledger().month(day).partial)
    }
    private fun send(client:okhttp3.OkHttpClient)=client.newCall(
        okhttp3.Request.Builder().url("http://localhost/").build()).execute().use{it.code}
    private fun meteredClient(reached:()->Unit)=okhttp3.OkHttpClient.Builder().addInterceptor(ledger())
        .addInterceptor{chain->
        reached()
        okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("ok")
            .body(okhttp3.ResponseBody.create(null,"{\"choices\":[],\"usage\":{\"prompt_tokens\":3,\"prompt_cache_hit_tokens\":1,\"completion_tokens\":2}}")).build()
    }.build()
    /**
     * The meter only counts: an older readable count must not stop every question he asks, and stays marked as
     * incomplete.
     */
    @Test fun aRecoveredOlderCountStillLetsQuestionsThroughAndStaysIncomplete() {
        broken()
        var sent=0
        val client=meteredClient{sent++}
        repeat(2){assertEquals(200,send(client))}
        assertEquals(2,sent)
        assertEquals(2L,ledger().day(LocalDate.now())!!.calls)
        assertFalse(period().first.complete);assertEquals(count.calls,period().first.day!!.calls)
    }
    /** The counter only informs him: none of these may leave him without an answer, and none may look fully counted. */
    @Test fun memoryThatTakesNoWritesStillLetsHisQuestionsThrough() {
        val refusals=listOf<Pair<()->Unit,()->Unit>>(
            {SecureJson.restoreHeld=true} to {SecureJson.restoreHeld=false},
            {SecureJson.restoring=true} to {SecureJson.restoring=false},
            {DeviceKey.override={null}} to {DeviceKey.override={key}},
            {SecureJson.vaultDamaged=true} to {SecureJson.vaultDamaged=false})
        refusals.forEachIndexed { i,(begin,end) ->
            val today=LocalDate.now()
            seed(count);file.parentFile!!.listFiles()!!.filter{it.name.contains("uncounted")}.forEach{it.delete()}
            var sent=0
            begin()
            try { repeat(2){assertEquals("case $i",200,send(meteredClient{sent++}))} } finally { end() }
            assertEquals(2,sent)
            assertFalse("case $i: today cannot look complete",ledger().measuredDay(today).complete)
            assertTrue(ledger().month(today).partial)
            assertEquals("one mark a day",1,file.parentFile!!.listFiles()!!.count{it.name.contains("uncounted")})
        }
    }
    @Test fun whenNothingAtAllCanBeWrittenNothingIsSentAndHeIsToldPlainly() {
        seed(count);SecureJson.restoreHeld=true
        val dir=file.parentFile!!;val held=File(dir.parentFile,"held-aside")
        assertTrue(dir.renameTo(held));dir.writeText("obstacle")
        var sent=0
        val failure=try{runCatching{send(meteredClient{sent++})}.exceptionOrNull()}
            finally{SecureJson.restoreHeld=false;assertTrue(dir.delete());assertTrue(held.renameTo(dir))}
        assertEquals(0,sent)
        assertTrue("$failure",failure is org.ecangi.agent.iaaa.ProviderFailure.Unavailable)
        assertEquals(org.ecangi.agent.iaaa.UsageUncounted.refused(),(
            failure as org.ecangi.agent.iaaa.ProviderFailure.Unavailable).text)
    }
}
