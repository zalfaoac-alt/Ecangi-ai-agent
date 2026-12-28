package org.ecangi.agent.iaaa.provider
import android.content.SharedPreferences
import java.lang.reflect.Proxy
import java.time.*
import java.math.BigInteger
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.junit.Test
import org.junit.Assert.assertTrue
class IndependentDifferential16 {
 private fun store(month:Long,budget:Long):SpendMeter.Store {
  val d=LocalDate.now(ZoneOffset.UTC)
  val values=mapOf("backup:budget" to budget,"backup:month:${d.toString().take(7)}" to month)
  val p=Proxy.newProxyInstance(SharedPreferences::class.java.classLoader,arrayOf(SharedPreferences::class.java)){_,m,a->
   when(m.name){"getLong"->values[a[0] as String]?:a[1];"getBoolean"->a[1];else->error(m.name)}
  } as SharedPreferences
  return SpendMeter.Store(p,ZoneOffset.UTC)
 }
 @Test fun backupReservationAgreesWithUnboundedIntegerOracleAtLongLimit(){
  val pairs=listOf(50L to 40L,Long.MAX_VALUE-100L to 200L,Long.MAX_VALUE-100L to 100L,Long.MAX_VALUE-100L to 101L)
  val cap=Long.MAX_VALUE
  val discrepancies=pairs.mapNotNull{(spent,request)->
   val meter=BackupMind.meter(store(spent,cap),{"unknown"},{"cap"})
   val admitted=runCatching{meter.before();meter.reserve(request)}.isSuccess
   val expected=BigInteger.valueOf(spent).add(BigInteger.valueOf(request))<=BigInteger.valueOf(cap)
   println("spent=$spent bound=$request actual=$admitted oracle=$expected")
   if(admitted!=expected) "$spent+$request" else null
  }
  assertTrue(discrepancies.toString(),discrepancies.isEmpty())
 }
}
