package org.ecangi.agent.iaaa.spend
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Test
import org.junit.Assert.*
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit
class PrimaryBudgetAudit {
 private val at=Instant.parse("2026-12-25T12:00:00Z")
 private class Chain(private val failure:Boolean=false, private val bound:SpendBound?=null, private val reply:String="""{"model":"deepseek-flash","choices":[]}"""):Interceptor.Chain {
  private val req=Request.Builder().url("https://api.deepseek.com/chat/completions").tag(SpendBound::class.java,bound).build()
  var sent=0
  override fun request()=req
  override fun proceed(request:Request):Response{
   sent++
   if(failure)throw IOException("synthetic response lost after dispatch")
   return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(reply.toResponseBody("application/json".toMediaType())).build()
  }
  override fun connection():Connection?=null
  override fun call():Call=throw UnsupportedOperationException()
  override fun connectTimeoutMillis()=0
  override fun withConnectTimeout(timeout:Int,unit:TimeUnit)=this
  override fun readTimeoutMillis()=0
  override fun withReadTimeout(timeout:Int,unit:TimeUnit)=this
  override fun writeTimeoutMillis()=0
  override fun withWriteTimeout(timeout:Int,unit:TimeUnit)=this
 }
 @Test fun cappedPrimaryMustNotDispatchWhenRecordedMonthCostIsUnknown() {
  val chain=Chain()
  val interceptor=SpendInterceptor({SpendMeter.Status(0,0,false,1_000_000,true)},{_,_->},{ "budget" },{at})
  val refusal=runCatching{interceptor.intercept(chain).close()}.exceptionOrNull()
  assertEquals("unknown month cost with an owner cap must stop before paid dispatch",0,chain.sent)
  assertTrue(refusal is SpendMeter.BudgetReached)
 }
 @Test fun lostPaidReplyMustRecordUnknownCostForBudgetAdmission() {
  val chain=Chain(failure=true);val recorded=mutableListOf<Long?>()
  val interceptor=SpendInterceptor({SpendMeter.Status(0,0,false,1_000_000)},{_,cost->recorded+=cost},{"budget"},{at})
  assertTrue(runCatching{interceptor.intercept(chain)}.exceptionOrNull() is IOException)
  assertEquals(1,chain.sent)
  assertEquals("a lost response after dispatch must be recorded as unknown rather than no usage",listOf<Long?>(null),recorded)
 }
 @Test fun noOwnerCapMustNotBlockUnknownUsage(){
  val chain=Chain();val interceptor=SpendInterceptor({SpendMeter.Status(0,0,true,null,true)},{_,_->},{"budget"},{at})
  interceptor.intercept(chain).close();assertEquals(1,chain.sent)
 }

 @Test fun nextRequestBoundMustFitRemainingConfiguredBudget(){
  val chain=Chain(bound=SpendBound(700));val interceptor=SpendInterceptor({SpendMeter.Status(0,400,false,1000)},{_,_->},{"budget"},{at})
  val refusal=runCatching{interceptor.intercept(chain).close()}.exceptionOrNull()
  assertEquals("400 already spent plus this request bound 700 exceeds owner's 1000 cap",0,chain.sent)
  assertTrue(refusal is SpendMeter.BudgetReached)
 }
 @Test fun configuredCapCannotAuthorizeARequestWithoutKnownUpperBound(){
  val chain=Chain(bound=null);val interceptor=SpendInterceptor({SpendMeter.Status(0,0,false,1000)},{_,_->},{"budget"},{at})
  val refusal=runCatching{interceptor.intercept(chain).close()}.exceptionOrNull()
  assertEquals("a capped request with no known upper bound may exceed the cap",0,chain.sent)
  assertTrue(refusal is SpendMeter.BudgetReached)
 }
}
