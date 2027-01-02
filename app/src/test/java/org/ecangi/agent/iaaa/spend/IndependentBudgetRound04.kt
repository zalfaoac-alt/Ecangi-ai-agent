package org.ecangi.agent.iaaa.spend
import android.content.SharedPreferences
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
class IndependentBudgetRound04 {
    private val time=Instant.parse("2026-12-12T12:00:00Z")
    private fun response(r:Request)=Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message(
        "synthetic")
        .body("""{"model":"deepseek-flash","usage":{"prompt_tokens":1,"prompt_cache_hit_tokens":0,"completion_tokens":1}}""".toResponseBody()).build()
    private fun request(bound:SpendBound?,label:String)=Request.Builder().url("https://synthetic.invalid/$label").tag(
        SpendBound::class.java,bound).build()
    @Test fun aSmallerBudgetSetWhileARequestIsOnItsWayMustFailClosed() {
        val state=AtomicReference(SpendMeter.Status(0,0,false,1_000_000))
        val meter=SpendInterceptor({state.get()},{_,_->},{"synthetic budget"},{time})
        val firstEntered=CountDownLatch(1);val release=CountDownLatch(1);val secondSent=AtomicInteger()
        val client=OkHttpClient.Builder().addInterceptor(meter).addInterceptor { chain->
            if(chain.request().url.encodedPath=="/first"){firstEntered.countDown();check(
                release.await(5,TimeUnit.SECONDS))}
            else secondSent.incrementAndGet()
            response(chain.request()) // all requests terminate here, no network
        }.build()
        val executor=Executors.newSingleThreadExecutor()
        try {
            val first=executor.submit { client.newCall(request(SpendBound(900_000),"first")).execute().close() }
            assertTrue(firstEntered.await(5,TimeUnit.SECONDS))
            state.set(SpendMeter.Status(0,0,false,100))
            val attempt=runCatching { client.newCall(request(SpendBound(80),"second")).execute().close() }
            println("new cap=100 pending cost=900000 next bound=80 fake second " +
                "calls=${secondSent.get()} exception=${attempt.exceptionOrNull()?.javaClass?.simpleName}")
            release.countDown();first.get(5,TimeUnit.SECONDS)
            assertTrue("What is on its way still counts when the owner sets a smaller " +
                "budget",attempt.exceptionOrNull() is SpendMeter.BudgetReached)
            assertEquals(0,secondSent.get())
        } finally {release.countDown();executor.shutdownNow()}
    }
    @Test fun failedPersistentBudgetCommitCannotBeSilentlyReportedAsSaved() {
        val disk=mutableMapOf<String,Any>();val process=mutableMapOf<String,Any>();var commitAttempts=0
        fun P(state:MutableMap<String,Any>):SharedPreferences =
            java.lang.reflect.Proxy.newProxyInstance(SharedPreferences::class.java.classLoader,
                arrayOf(SharedPreferences::class.java)) { _, method, args ->
                when (method.name) {
                    "getLong", "getBoolean" -> state[args[0] as String] ?: args[1]
                    "edit" -> {
                        val changes=mutableMapOf<String,Any?>()
                        fun applyChanges() { changes.forEach { (k,v) -> if(v==null)state.remove(k) else state[k]=v } }
                        java.lang.reflect.Proxy.newProxyInstance(SharedPreferences.Editor::class.java.classLoader,
                            arrayOf(SharedPreferences.Editor::class.java)) { proxy, edit, values ->
                            when (edit.name) {
                                "putLong", "putBoolean" -> { changes[values[0] as String]=values[1]; proxy }
                                "remove" -> { changes[values[0] as String]=null; proxy }
                                "apply" -> { applyChanges(); null }
                                "commit" -> { commitAttempts++; applyChanges(); false } // memory updated, disk failure
                                else -> error("unexpected editor method")
                            }
                        }
                    }
                    else -> error("unexpected preferences method")
                }
            } as SharedPreferences
        val prefs=P(process)
        val meter=SpendMeter.Store(prefs,ZoneOffset.UTC)
        val result=runCatching { meter.setBudget("deepseek",0.01) }
        val immediate=meter.status("deepseek",LocalDate.of(2026,12,12)).budget
        val persisted=SpendMeter.Store(P(disk),ZoneOffset.UTC).status("deepseek",LocalDate.of(2026,12,12)).budget
        println("failed commit attempts=$commitAttempts caller " +
            "success=${result.isSuccess} immediate=$immediate restart=$persisted")
        assertEquals(1,commitAttempts)
        assertTrue("Failure to durably save financial cap must be visible",result.isFailure)
        assertTrue(meter.status("deepseek",LocalDate.of(2026,12,12)).budgetSaveFailed)
        assertTrue("The same-process paid gate must fail closed",SpendMeter.Store(prefs,ZoneOffset.UTC).status(
            "deepseek").reached)
    }
    @Test fun tinyNonzeroSpendMustNotDisplayAsZero() {
        val view=SpendMeter.usd(1)
        println("one micro-dollar display=$view")
        assertNotEquals("Positive cost should not display as four-decimal zero","\$0.0000",view)
    }
    @Test fun knownBoundConcurrentControlReservesBothRequestsTogether() {
        val meter=SpendInterceptor({SpendMeter.Status(0,0,false,100)},{_,_->},{"cap"},{time})
        val entered=CountDownLatch(1);val release=CountDownLatch(1);val secondWire=AtomicInteger()
        val client=OkHttpClient.Builder().addInterceptor(meter).addInterceptor{chain->
            if(chain.request().url.encodedPath=="/first"){entered.countDown();check(release.await(5,TimeUnit.SECONDS))}
            else secondWire.incrementAndGet()
            response(chain.request())
        }.build()
        val executor=Executors.newSingleThreadExecutor()
        try{
            val first=executor.submit{client.newCall(request(SpendBound(70),"first")).execute().close()}
            assertTrue(entered.await(5,TimeUnit.SECONDS))
            assertTrue(runCatching{client.newCall(request(SpendBound(40),"second")).execute().close()}
                .exceptionOrNull() is SpendMeter.BudgetReached)
            assertEquals(0,secondWire.get())
            release.countDown();first.get(5,TimeUnit.SECONDS)
        }finally{release.countDown();executor.shutdownNow()}
    }
}
