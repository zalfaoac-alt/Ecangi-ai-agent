package org.ecangi.agent.iaaa.provider
import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Test
import org.junit.Assert.assertTrue
class IndependentModelMatrix09 {
 @Test fun providerModeDecodeMatrixNeverReopensPaidRouteForMalformedStoredChoice(){
  val inputs=listOf(null,"","AUTO","PAID_ONLY","FREE_ONLY","FREE_FIRST","corrupt","free_only",5,true)
  val errors=mutableListOf<String>()
  for(v in inputs){
   val p=Proxy.newProxyInstance(SharedPreferences::class.java.classLoader,arrayOf(
       SharedPreferences::class.java)){_,m,a->
    if(m.name=="getString") when(v){null->a[1];is String->v;else->throw ClassCastException("corrupted stored type")}
    else error(m.name)
   } as SharedPreferences
   val expected=if(v==null||v=="")ProviderMode.AUTO else
       ProviderMode.entries.firstOrNull{it.name==v}?:ProviderMode.FREE_ONLY
   val actual=runCatching{FreeProviderPolicy(p){"synthetic-identity"}.mode}.getOrNull()
   if(actual!=expected)errors+="raw=$v expected=$expected actual=$actual"
  }
  println("provider decode cases=${inputs.size} violations=$errors")
  assertTrue(errors.toString(),errors.isEmpty())
 }
}
