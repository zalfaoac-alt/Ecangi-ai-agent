package org.ecangi.agent.iaaa.provider

import android.content.SharedPreferences
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class BackupModelTest {
    private class Keys(var value: String = "") : BackupModel.Store.Keys {
        override fun read() = value
        override fun save(value: String) { this.value = value }
        override fun clear() { value = "" }
    }
    private fun prefs(): SharedPreferences {
        val stored = mutableMapOf<String, String>()
        return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences::class.java)) { _, m, a ->
            when (m.name) {
                "getString" -> stored[a[0]] ?: a[1]
                "edit" -> Proxy.newProxyInstance(javaClass.classLoader,
                    arrayOf(SharedPreferences.Editor::class.java)) { p, e, v ->
                    when (e.name) {
                        "putString" -> { stored[v[0] as String] = v[1] as String; p }
                        "remove" -> { stored.remove(v[0]); p }
                        "commit" -> true
                        else -> error(e.name)
                    }
                }
                else -> error(m.name)
            }
        } as SharedPreferences
    }
    private fun model(url: String = "https://api.one.example/v1") =
        checkNotNull(BackupModel.of("One", url, "m-1", "0,5", "2"))

    @Test fun onlyAPlainHttpsAddressIsAccepted() {
        assertEquals("https://api.one.example/v1", BackupModel.address(" https://api.one.example/v1/chat/completions "))
        assertEquals("https://api.one.example/v1/chat/completions", model().endpoint)
        listOf("http://api.one.example/v1", "https://u:p@api.one.example/v1", "https://api.one.example/v1?k=1",
            "api", "")
            .forEach { assertNull(it, BackupModel.address(it)) }
    }

    @Test fun everyFieldIsRequiredAndPricesCannotBeNegative() {
        assertNull(BackupModel.of("x", "https://a.example/v1", "", "0", "0"))
        assertNull(BackupModel.of("x", "https://a.example/v1", "m", "", "0"))
        assertNull(BackupModel.of("x", "https://a.example/v1", "m", "0", "-1"))
        assertEquals("a.example", BackupModel.of(" ", "https://a.example/v1", "m", "0", "0")?.name)
        assertFalse(model().shareAll)
    }

    @Test fun costUsesTheOwnersPricesAndUnknownIsNeverZero() {
        val usage = JSONObject("""{"prompt_tokens":1000000,"completion_tokens":500000}""")
        assertEquals(1_500_000L, model().costMicros(usage))
        assertNull(model().costMicros(null))
        assertNull(model().costMicros(JSONObject("""{"prompt_tokens":3}""")))
    }

    @Test fun settingsSurviveSavingAndTheKeyIsNotAmongThem() {
        val prefs = prefs()
        val keys = Keys()
        assertTrue(BackupModel.Store(prefs, keys).save(model().copy(shareAll = true), " secret-key "))
        val read = checkNotNull(BackupModel.Store(prefs, keys).read())
        assertEquals("secret-key", keys.value)
        assertEquals(model().copy(shareAll = true), read)
        assertFalse(read.toJson().contains("secret-key"))
    }

    @Test fun aSavedKeyIsNeverReusedForAnotherCompany() {
        val store = BackupModel.Store(prefs(), Keys())
        assertFalse(store.save(model(), ""))
        assertTrue(store.save(model(), "k1"))
        assertTrue(store.save(model("https://api.one.example/v2"), ""))
        assertFalse(store.save(model("https://api.two.example/v1"), ""))
        assertEquals("api.one.example", store.read()?.host)
    }

    @Test fun anyChangeOfAddressModelOrKeyVoidsThePassedExam() {
        val store = BackupModel.Store(prefs(), Keys())
        store.save(model(), "k1")
        store.update { it.copy(passed = it.fingerprint("k1")) }
        assertTrue(checkNotNull(store.read()).accepted("k1"))
        store.save(checkNotNull(store.read()), "")
        assertTrue(checkNotNull(store.read()).accepted("k1"))
        store.save(checkNotNull(store.read()), "k2")
        assertFalse(checkNotNull(store.read()).accepted("k2"))
        assertFalse(model().copy(model = "m-2", passed = model().fingerprint("k1")).accepted("k1"))
        store.remove()
        assertNull(store.read())
        assertEquals("", store.key())
    }

    @Test fun damagedSettingsAreIgnored() { assertNull(BackupModel.fromJson("{")) }

    @Test fun itIsTheMainMindOnlyWithHisConsentToSeeEverything() {
        assertFalse(model().copy(first = true).main)
        assertTrue(model().copy(first = true, shareAll = true).main)
    }

    @Test fun hisApprovalNamesTheModelAndEndsWithAnyChange() {
        val id = model().id("k1")
        assertTrue(id, id.startsWith("backup:api.one.example/m-1#"))
        assertEquals("backup", SpendMeter.account(id))
        assertEquals("deepseek", SpendMeter.account("deepseek"))
        assertNotEquals(id, model().id("k2"))
        assertNotEquals(id, model().copy(model = "m-2").id("k1"))
        assertFalse(id.contains("k1"))
    }

    @Test fun unattendedWorkAcceptsOnlyTheApprovedModelAtKnownPrices() {
        val prices = BackupMind(model(), "k1").prices
        assertTrue(prices.known("m-1"))
        assertFalse(prices.known("m-2"))
        assertEquals(5L, prices.cost("""{"usage":{"prompt_tokens":2,"completion_tokens":2}}"""))
        assertNull(prices.cost("""{"choices":[]}"""))
    }

    @Test fun readingPicturesIsForgottenWithTheExam() {
        val store = BackupModel.Store(prefs(), Keys())
        store.save(model(), "k1")
        store.update { it.copy(passed = it.fingerprint("k1"), sees = true) }
        store.save(checkNotNull(store.read()), "")
        assertTrue(checkNotNull(store.read()).sees)
        store.save(checkNotNull(store.read()), "k2")
        assertFalse(checkNotNull(store.read()).sees)
    }

    @Test fun aClearFailureEndsAnEarlierPassAndAnUnheldExamDoesNot() {
        val passed = model().examined(ModelExam.Result.PASSED, "k1", true)
        assertTrue(passed.accepted("k1") && passed.sees)
        listOf(ModelExam.Result.NO_TOOLS, ModelExam.Result.WRONG_ANSWER, ModelExam.Result.BAD_KEY).forEach {
            val failed = passed.examined(it, "k1", false)
            assertFalse(it.name, failed.accepted("k1") || failed.sees)
        }
        listOf(ModelExam.Result.UNREACHABLE, ModelExam.Result.BUDGET).forEach {
            assertEquals(passed, passed.examined(it, "k1", false))
        }
    }

    @Test fun aKeyThatCannotBeSentIsNotSaved() {
        val store = BackupModel.Store(prefs(), Keys())
        assertFalse(store.save(model(), "key\nwith a line"))
        assertFalse(store.save(model(), "مفتاح"))
        assertNull(store.read())
    }
}
