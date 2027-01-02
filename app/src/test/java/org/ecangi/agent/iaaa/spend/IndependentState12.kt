package org.ecangi.agent.iaaa.spend
import android.content.SharedPreferences
import java.lang.reflect.Proxy
import java.time.*
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
class IndependentState12 {
 private val at=Instant.parse("2026-12-20T00:00:00Z")
 private val day=LocalDate.of(2026,12,20)
 private class Storage {
  val disk=mutableMapOf<String,Any>()
  fun open():SharedPreferences {
   val live=disk.toMutableMap()
   return Proxy.newProxyInstance(SharedPreferences::class.java.classLoader,arrayOf(
       SharedPreferences::class.java)){_,m,a->
    when(m.name){
     "getLong","getBoolean"->live[a[0] as String]?:a[1]
     "edit"->{val writes=mutableMapOf<String,Any>();Proxy.newProxyInstance(
         SharedPreferences.Editor::class.java.classLoader,arrayOf(SharedPreferences.Editor::class.java)){p,e,v->
      when(e.name){"putLong","putBoolean"->{writes[v[0] as String]=v[1];p};"apply"->{live.putAll(
          writes);null};"commit"->{live.putAll(writes);disk.putAll(writes);true};else->error(e.name)}
     }}
     else->error(m.name)
    }
   } as SharedPreferences
  }
 }
 @Test fun accountingAcknowledgedBeforeProcessDeathMustBeDurable(){
  val disk=Storage();val s=SpendMeter.Store(disk.open(),ZoneOffset.UTC)
  s.setBudget("deepseek",0.000100);s.record("deepseek",at,100)
  assertTrue(s.status("deepseek",day).reached)
  val reopened=SpendMeter.Store(disk.open(),ZoneOffset.UTC).status("deepseek",day)
  println("reopened budget=${reopened.budget} month=${reopened.month} reached=${reopened.reached}")
  assertEquals(100L,reopened.month);assertTrue(reopened.reached)
 }
 @Test fun explicitBudgetRemainsDurableControl(){
  val disk=Storage();SpendMeter.Store(disk.open(),ZoneOffset.UTC).setBudget("deepseek",0.000100)
  assertEquals(100L,SpendMeter.Store(disk.open(),ZoneOffset.UTC).status("deepseek",day).budget)
 }
}
