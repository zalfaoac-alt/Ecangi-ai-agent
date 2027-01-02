package org.ecangi.agent.iaaa.spend
import android.content.SharedPreferences
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.lang.reflect.Proxy
import java.time.*
class IndependentBoundary10 {
 private val date=LocalDate.of(2026,12,20)
 private val time=date.atStartOfDay(ZoneOffset.UTC).toInstant()
 private fun prefs(data:MutableMap<String,Any>):SharedPreferences =
  Proxy.newProxyInstance(SharedPreferences::class.java.classLoader,arrayOf(SharedPreferences::class.java)){
      _, method,args ->
   when(method.name){
    "getLong","getBoolean" -> data[args[0] as String]?:args[1]
    "edit" -> Proxy.newProxyInstance(SharedPreferences.Editor::class.java.classLoader,arrayOf(
        SharedPreferences.Editor::class.java)){ p,m,a ->
     when(m.name){
      "putLong","putBoolean" -> {data[a[0] as String]=a[1];p}
      "remove" -> {data.remove(a[0] as String);p}
      "apply" -> null
      "commit" -> true
      else -> error("unexpected editor")
     }
    }
    else -> error("unexpected getter")
   }
  } as SharedPreferences
 @Test fun chargeAdditionOverflowCannotReopenABudget(){
  val data=mutableMapOf<String,Any>("deepseek:budget" to 100L)
  val meter=SpendMeter.Store(prefs(data),ZoneOffset.UTC)
  meter.record("deepseek",time,Long.MAX_VALUE-10)
  meter.record("deepseek",time,20)
  val status=meter.status("deepseek",date)
  println("overflow day=${status.day} month=${status.month} reached=${status.reached}")
  var dispatched=0
  val client=okhttp3.OkHttpClient.Builder().addInterceptor(SpendInterceptor({meter.status("deepseek",date)},
      {_,_->},{"cap"},{time})).addInterceptor { chain ->
    dispatched++
    okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1)
      .code(200).message("synthetic").body(okhttp3.ResponseBody.create(null,"{}")).build()
  }.build()
  val request=okhttp3.Request.Builder().url("https://synthetic.invalid/").tag(SpendBound::class.java,SpendBound(1))
      .build()
  val outcome=runCatching{client.newCall(request).execute().close()}
  println("synthetic paid dispatches=$dispatched, refusal=${outcome.exceptionOrNull()?.javaClass?.simpleName}")
  assertEquals("Overflow must not allow a paid wire request",0,dispatched)
  assertTrue(status.day>=0&&status.month>=0&&status.reached)
 }
 @Test fun negativeCostCannotReducePreviouslyRecordedSpend(){
  val meter=SpendMeter.Store(prefs(mutableMapOf("deepseek:budget" to 100L)),ZoneOffset.UTC)
  meter.record("deepseek",time,100)
  runCatching{meter.record("deepseek",time,-99)}
  assertTrue("Negative malformed receipt cannot reopen paid route",meter.status("deepseek",date).reached)
 }
 @Test fun ordinaryNonnegativeCostStillAdds(){
  val meter=SpendMeter.Store(prefs(mutableMapOf("deepseek:budget" to 100L)),ZoneOffset.UTC)
  meter.record("deepseek",time,20);meter.record("deepseek",time,30)
  assertEquals(50L,meter.status("deepseek",date).month)
 }
}
