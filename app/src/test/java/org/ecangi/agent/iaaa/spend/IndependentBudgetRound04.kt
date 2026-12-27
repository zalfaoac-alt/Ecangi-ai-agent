package org.ecangi.agent.iaaa.spend
import android.content.SharedPreferences
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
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
    private fun response(r:Request)=Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(200).message("synthetic")
        .body("""{"model":"deepseek-flash","usage":{"prompt_tokens":1,"prompt_cache_hit_tokens":0,"completion_tokens":1}}""".toResponseBody()).build()
    private fun request(bound:SpendBound?,label:String)=Request.Builder().url("https://synthetic.invalid/$label").tag(SpendBound::class.java,bound).build()
    @Test fun budgetAddedWhileUnboundedRequestInFlightMustFailClosed() {
        val state=AtomicReference(SpendMeter.Status(0,0,false,null))
        val meter=SpendInterceptor({state.get()},{_,_->},{"synthetic budget"},{time})
        val firstEntered=CountDownLatch(1);val release=CountDownLatch(1);val secondSent=AtomicInteger()
        val client=OkHttpClient.Builder().addInterceptor(meter).addInterceptor { chain->
            if(chain.request().url.encodedPath=="/first"){firstEntered.countDown();check(release.await(5,TimeUnit.SECONDS))}
            else secondSent.incrementAndGet()
            response(chain.request()) // all requests terminate here, no network
        }.build()
        val executor=Executors.newSingleThreadExecutor()
        try {
            val first=executor.submit { client.newCall(request(null,"first")).execute().close() }
            assertTrue(firstEntered.await(5,TimeUnit.SECONDS))
            state.set(SpendMeter.Status(0,0,false,100))
            val attempt=runCatching { client.newCall(request(SpendBound(80),"second")).execute().close() }
            println("new cap=100 pending cost=unbounded next bound=80 fake second calls=${secondSent.get()} exception=${attempt.exceptionOrNull()?.javaClass?.simpleName}")
            release.countDown();first.get(5,TimeUnit.SECONDS)
            assertTrue("Unknown in-flight potential charge cannot be treated as zero when owner activates cap",attempt.exceptionOrNull() is SpendMeter.BudgetReached)
            assertEquals(0,secondSent.get())
        } finally {release.countDown();executor.shutdownNow()}
    }
    @Test fun failedPersistentBudgetCommitCannotBeSilentlyReportedAsSaved() {
        val disk=mutableMapOf<String,Any>();val process=mutableMapOf<String,Any>();var commitAttempts=0
        class P(private val state:MutableMap<String,Any>):SharedPreferences {
            override fun getLong(k:String,d:Long)=state[k] as? Long?:d
            override fun getBoolean(k:String,d:Boolean)=state[k] as? Boolean?:d
            override fun edit():SharedPreferences.Editor=object:SharedPreferences.Editor {
                val changes=mutableMapOf<String,Any?>()
                override fun putLong(k:String,v:Long)=apply{changes[k]=v}
                override fun putBoolean(k:String,v:Boolean)=apply{changes[k]=v}
                override fun remove(k:String)=apply{changes[k]=null}
                override fun apply(){changes.forEach{(k,v)->if(v==null)state.remove(k) else state[k]=v}}
                override fun commit():Boolean {commitAttempts++;apply();return false} // memory updated, disk failure
            }
        }
        val prefs=P(process)
        val meter=SpendMeter.Store(prefs,ZoneOffset.UTC)
        val result=runCatching { meter.setBudget("deepseek",0.01) }
        val immediate=meter.status("deepseek",LocalDate.of(2026,12,12)).budget
        val persisted=SpendMeter.Store(P(disk),ZoneOffset.UTC).status("deepseek",LocalDate.of(2026,12,12)).budget
        println("failed commit attempts=$commitAttempts caller success=${result.isSuccess} immediate=$immediate restart=$persisted")
        assertEquals(1,commitAttempts)
        assertTrue("Failure to durably save financial cap must be visible",result.isFailure)
        assertTrue(meter.status("deepseek",LocalDate.of(2026,12,12)).budgetSaveFailed)
        assertTrue("The same-process paid gate must fail closed",SpendMeter.Store(prefs,ZoneOffset.UTC).status("deepseek").reached)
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
            assertTrue(runCatching{client.newCall(request(SpendBound(40),"second")).execute().close()}.exceptionOrNull() is SpendMeter.BudgetReached)
            assertEquals(0,secondWire.get())
            release.countDown();first.get(5,TimeUnit.SECONDS)
        }finally{release.countDown();executor.shutdownNow()}
    }
}
