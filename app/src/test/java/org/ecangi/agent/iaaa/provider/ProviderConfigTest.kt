package org.ecangi.agent.iaaa.provider

import android.content.SharedPreferences
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderConfigTest {
    private fun store(): BackupModel.Store {
        val values = mutableMapOf<String,String>()
        val prefs = Proxy.newProxyInstance(javaClass.classLoader,arrayOf(SharedPreferences::class.java)) { _, m, a ->
            when(m.name) {
                "getString" -> values[a[0]] ?: a[1]
                "edit" -> Proxy.newProxyInstance(javaClass.classLoader,arrayOf(SharedPreferences.Editor::class.java)) {
                    p,e,v ->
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

    @Test fun draftKeyCanOnlyDiscoverOrSaveAndTestItsOwnOrigin() = runBlocking {
        val a = "https://a.example/v1"
        val b = "https://b.example/v1"
        val store=store()
        MockWebServer().use { first ->
            MockWebServer().use { second ->
                first.enqueue(MockResponse().setBody("""{"data":[{"id":"m"}]}"""))
                second.enqueue(MockResponse().setBody("""{"data":[{"id":"m"}]}"""))
                second.enqueue(MockResponse().setBody("""{"choices":[{"message":{"content":"ok"}}]}"""))
                val client=OkHttpClient.Builder().addInterceptor { chain ->
                    val original=chain.request()
                    val server=if(original.url.host=="a.example") first else second
                    chain.proceed(original.newBuilder().url(server.url(original.url.encodedPath)).build())
                }.build()
                fun draft(raw:String,entered:String,dest:String) = BackupModel.draftKey(raw,entered,dest)
                assertEquals("m",ProviderCatalog(client).discover(a,draft("dummy-A",a,a)).single().id)
                assertEquals("Bearer dummy-A",first.takeRequest().getHeader("Authorization"))
                val m=checkNotNull(BackupModel.of("B",b,"m","0","0"))
                for (destination in listOf(b,"https://a.example:8443/v1")) {
                    val stale=draft("dummy-A",a,destination)
                    assertEquals("",stale)
                    assertTrue(runCatching { ProviderCatalog(client).discover(destination,stale) }.isFailure)
                    assertFalse(store.save(m.copy(baseUrl=destination),stale))
                }
                assertEquals(0,second.requestCount)
                assertEquals(1,first.requestCount)
                assertEquals("dummy-A",draft("dummy-A",a,"https://a.example/v2"))
                assertEquals("m",ProviderCatalog(client).discover(b,draft("dummy-B",b,b)).single().id)
                assertTrue(store.save(m,draft("dummy-B",b,b)))
                val meter=object:ModelMeter { override fun before()=Unit; override fun after(micros:Long?)=Unit }
                OpenAiCompatibleProvider(m,store.key(),meter,client).complete(JSONArray(),JSONArray(),"none")
                repeat(2){ assertEquals("Bearer dummy-B",second.takeRequest().getHeader("Authorization")) }
            }
        }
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

    @Test fun aPriceTypedWithArabicDigitsIsRead() {
        fun priced(text: String) = BackupModel.of("M", "https://example.com/v1", "m", text, "0")
        val one = checkNotNull(priced("1.5"))
        for (typed in listOf("١٫٥", "۱.۵", "1,5", " ١.٥ ")) assertEquals(typed, one, priced(typed))
        assertEquals(null, priced("abc"))
        assertEquals(null, priced("-١"))
    }
}
