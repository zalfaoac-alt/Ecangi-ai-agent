package org.ecangi.agent.iaaa.provider

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test

class ProviderConfigTest {
    private fun store(): BackupModel.Store {
        val values = mutableMapOf<String,String>()
        val prefs = Proxy.newProxyInstance(javaClass.classLoader,arrayOf(SharedPreferences::class.java)) { _, m, a ->
            when(m.name) {
                "getString" -> values[a[0]] ?: a[1]
                "edit" -> Proxy.newProxyInstance(javaClass.classLoader,arrayOf(SharedPreferences.Editor::class.java)) { p,e,v ->
                    when(e.name) {
                        "putString" -> { values[v[0] as String]=v[1] as String; p }
                        "remove" -> { values.remove(v[0]); p }
                        "commit" -> true
                        else -> error(e.name)
                    }
                }
                else -> error(m.name)
            }
        } as SharedPreferences
        var key = ""
        return BackupModel.Store(prefs,object:BackupModel.Store.Keys {
            override fun read()=key
            override fun save(value:String){key=value}
            override fun clear(){key=""}
        })
    }

    @Test fun consentFollowsExactModelAndOriginAndNeverLeaksToNewPort() {
        val store=store()
        val m=checkNotNull(BackupModel.of("M","https://example.com/v1","m","0","0")).copy(shareAll=true,first=true)
        assertTrue(store.save(m,"secret"))
        assertEquals("secret",store.keyFor("https://example.com/v1/models"))
        assertEquals("",store.keyFor("https://example.com:8443/v1"))
        assertFalse(store.save(m.copy(baseUrl="https://example.com:8443/v1"),""))
        assertTrue(store.save(m.copy(model="n"),""))
        assertFalse(checkNotNull(store.read()).shareAll)
        assertFalse(checkNotNull(store.read()).first)
        assertFalse(checkNotNull(store.read()).toJson().contains("secret"))
    }

    @Test fun streamingAndContextSettingsPersistAndInvalidateEarlierApproval() {
        val store=store()
        val m=checkNotNull(BackupModel.of("M","https://example.com/v1","m","0","0"))
        assertTrue(store.save(m,"key"))
        store.update { it.copy(passed=it.fingerprint("key")) }
        assertTrue(checkNotNull(store.read()).accepted("key"))
        assertTrue(store.save(checkNotNull(store.read()).copy(stream=true,contextLimit=4096),""))
        val saved=checkNotNull(store.read())
        assertTrue(saved.stream)
        assertEquals(4096,saved.contextLimit)
        assertFalse(saved.accepted("key"))
    }
}
