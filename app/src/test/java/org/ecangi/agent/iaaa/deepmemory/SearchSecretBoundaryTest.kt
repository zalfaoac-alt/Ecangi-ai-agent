package org.ecangi.agent.iaaa.deepmemory

import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.ecangi.agent.iaaa.WebSearchNativeTool
import org.ecangi.agent.iaaa.governance.OutboundPolicy
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

/** SEC-R02: synthetic values only, every request ends at an in-process fake transport. */
class SearchSecretBoundaryTest {
    private val token = "fixture-opaque-auth-5831"
    private val password = "fixture-secret-9437"

    @Test fun explicitlyNamedOpaqueAuthenticationTokenIsNotSentToSearch() {
        val input = "weather access_token: $token"
        assertFalse(BackupSecretValues.text(input).contains(token))
        assertFalse(OutboundPolicy.forSearch(input).contains(token))
    }

    @Test fun sameExplicitForeignLanguagePasswordMustBeRemovedFromSearch() {
        val input = "weather 密码：$password"
        assertTrue(SecretFilter.isSecret(input))
        assertFalse(OutboundPolicy.forSearch(input).contains(password))
    }

    @Test fun generatedRecoveryFixtureCannotAppearInExternalSearchQuery() {
        val code = RecoveryCode.create() // unregistered synthetic code; not used or printed
        assertTrue(SecretFilter.isSecret(code))
        assertFalse(OutboundPolicy.forSearch("Explain this recovery code $code").contains(code))
    }

    @Test fun recoveryCodeNeverReachesAnySearchProvider() = runBlocking {
        val code = RecoveryCode.create()
        assertSearch("weather $code", "weather", code)
        assertSearch("weather " + code.removePrefix("EAGLE-"), "weather", code.removePrefix("EAGLE-"))
    }

    @Test fun explicitMultilingualPasswordNeverReachesAnySearchProvider() = runBlocking {
        assertSearch("weather 密码：$password", "weather", password)
    }

    @Test fun explicitAuthenticationTokenNeverReachesAnySearchProvider() = runBlocking {
        assertSearch("weather access_token: $token", "weather", token)
    }

    @Test fun ordinarySearchesStillReachAllProvidersUnchanged() = runBlocking {
        for (query in listOf("weather Beirut", "best password manager", "OTP not received")) {
            assertSearch(query, query)
        }
    }

    @Test fun nothingIsDispatchedWhenThereIsOnlyASecret() = runBlocking {
        val fake = FakeSearch()
        for (query in listOf(RecoveryCode.create(), "access_token: $token", "密码：$password")) {
            val answer = JSONObject(fake.tool.execute(JSONObject().put("query", query)))
            assertEquals(false, answer.opt("ok"))
            assertEquals("INVALID_QUERY", answer.getJSONObject("error").getString("code"))
        }
        assertTrue(fake.queries.isEmpty())
    }

    @Test fun previouslyRedactedSearchFormsStayRedacted() {
        assertEquals("reset wifi", OutboundPolicy.forSearch("reset wifi password: $password"))
        assertFalse(OutboundPolicy.forSearch("weather mypassword: $password").contains(password))
        assertEquals("", OutboundPolicy.forSearch("4111 1111 1111 1111"))
        assertFalse(OutboundPolicy.forSearch("IBAN LB62099900000001001901229114 bank").contains("LB62"))
    }

    @Test fun overlappingSearchSpansCannotLeaveAConfidentialFragment() = runBlocking {
        val code = RecoveryCode.create()
        assertSearch("weather password: $code", "weather", code)
    }

    /**
     * R02-C1: a comma after "password" only goes on with the sentence. The whole question reaches all four
     * providers.
     */
    @Test fun ordinaryQuestionsWithACommaStayWhole() = runBlocking {
        for (query in listOf("forgot password, iPhone 15 locked", "change SIM PIN, Android settings",
            "نسيت كلمة السر، حساب جيميل",
            "how to spin, bowling technique", "passkey vs password, OTP, SMS security",
            "forgot password, Windows 2019 server", "token: what is it", "bearer of bad news origin")) assertSearch(
                query, query)
    }

    /** R02-J1 (GPT): a value may also follow a comma and a short word. The question around it still goes out. */
    @Test fun aValueAfterACommaAndAShortWordIsStillFound() = runBlocking {
        for ((query, sent, secret) in listOf(
            Triple("help password, is fixture-code-7391", "help password, is", "7391"),
            Triple("my pin, it is 4821 on Android", "my pin, it is on Android", "4821"),
            Triple("نسيت كلمة السر، هي fixture-7391", "نسيت كلمة السر، هي", "7391"))) {
            assertSearch(query, sent, secret)
            val toModel = org.json.JSONArray().put(JSONObject().put("role", "user").put("content", query))
            assertFalse("the main model gets a stand-in too",
                org.ecangi.agent.iaaa.governance.Pseudonyms.hide(toModel).messages.toString().contains(secret))
        }
        assertSearch("help password, is it safe", "help password, is it safe")
    }

    /** R02-C2: a card number that stands first in a labelled value does not leave the rest of the value open. */
    @Test fun aWordAfterALabelledNumberIsStillPartOfTheSecret() = runBlocking {
        val last = "zq-fixture-7391"
        for (value in listOf("4111 1111 1111 1111 $last", "4111-1111-1111-1111, $last", "4111111111111111 $last",
            "٤١١١ ١١١١ ١١١١ ١١١١ $last", "sk-fixture0123456789abcdef $last", "api_key=fixture-83920 $last",
                "pin: $last")) {
            assertSearch("help password: $value", "help", last)
            assertFalse(SecretFilter.mask("help password: $value").contains(last))
        }
        assertSearch("help authorization: Bearer 4111 1111 1111 1111", "help", "1111")
        val fake = FakeSearch()
        assertEquals(false, JSONObject(
            fake.tool.execute(JSONObject().put("query", "password: 4111 1111 1111 1111 $last"))).opt("ok"))
        assertTrue(fake.queries.isEmpty())
    }

    /** Any label, in any of these scripts, with any mix of numbers, keys and codes before the last word. */
    @Test fun noMixOfLabelNumberAndKeyLeavesAPart() {
        val random = java.util.Random(7)
        fun <T> any(list: List<T>) = list[random.nextInt(list.size)]
        repeat(2000) {
            val query = any(listOf("", "weather Beirut ")) +
                any(listOf("password:", "pin =", "كلمة السر:", "密码：", "mypassword=", "otp :",
                "пароль:", "password: pin:")) + any(listOf("", " ")) +
                    any(listOf("", "4111 1111 1111 1111 ", "sk-fixture0123456789abcdef ",
                "LB62099900000001001901229114 ")) + any(listOf("", RecoveryCode.create() + " ")) + "zq-fixture-7391" +
                    any(listOf("", " tomorrow"))
            val sent = OutboundPolicy.forSearch(query)
            assertTrue("$query -> $sent", listOf("7391", "1111", "0123456", "LB62", "EAGLE").none { it in sent })
        }
    }

    @Test fun quotedWordsAndBareTokensDoNotReachASearch() = runBlocking {
        assertSearch("weather password: \"blue horse $password\" Beirut", "weather Beirut", "horse")
        for (named in listOf("Bearer", "token:", "secret =", "密码＝")) assertSearch(
            "weather $named $password", "weather", password)
    }

    /**
     * The labels Dot's line added (id token, client secret, cookie, passwd) hold in a search, and a short or
     * quoted token too.
     */
    @Test fun everyNamedCredentialStaysOutOfASearch() = runBlocking {
        for (label in listOf("id_token", "client_secret:", "private key:", "cookie", "passwd", "pwd", "refresh token"))
            assertSearch("weather ${label.trimEnd(':')}: $token Beirut", "weather Beirut", token)
        assertSearch("weather token: 583194 Beirut", "weather Beirut", "583194")
        assertSearch("weather token: \"blue horse\" Beirut", "weather Beirut", "horse")
        assertSearch("weather token: abcdefghijklmnopqrst Beirut", "weather Beirut", "abcdefghijklmnopqrst")
    }

    private suspend fun assertSearch(input: String, expected: String, secret: String? = null) {
        val fake = FakeSearch()
        val answer = JSONObject(fake.tool.execute(JSONObject().put("query", input)))
        assertEquals(listOf("api.tavily.com", "api.exa.ai", "html.duckduckgo.com",
            WebSearchNativeTool.wikipediaHost(expected)),
            fake.queries.map { it.first })
        assertTrue("Every provider must receive the safe query only", fake.queries.all { it.second == expected })
        if (secret != null) {
            assertTrue("No secret may reach any fake provider", fake.queries.none { it.second.contains(secret) })
            assertFalse("The search receipt must not echo the secret", answer.toString().contains(secret))
        }
        assertEquals("wikipedia", answer.getString("source"))
        assertEquals(1, answer.getJSONArray("results").length())
    }

    private class FakeSearch {
        val queries = mutableListOf<Pair<String, String>>()
        private val http = OkHttpClient.Builder()
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    throw AssertionError("Network access is forbidden in this test")
            })
            .addInterceptor { chain ->
                val request = chain.request()
                val host = request.url.host
                val query = when (host) {
                    "api.tavily.com", "api.exa.ai" -> JSONObject(Buffer().also {
                        checkNotNull(request.body).writeTo(it)
                    }.readUtf8()).getString("query")
                    "html.duckduckgo.com" -> checkNotNull(request.url.queryParameter("q"))
                    "en.wikipedia.org", "ar.wikipedia.org" -> checkNotNull(request.url.queryParameter("srsearch"))
                    else -> throw AssertionError("Unexpected fake search provider")
                }
                queries.add(host to query)
                val success = host.endsWith(".wikipedia.org")
                val body = if (success)
                    """{"query":{"search":[{"title":"Weather","pageid":1,"snippet":"Fixture"}]}}""" else "fixture fallback"
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(if (success) 200 else 403).message("fixture").body(body.toResponseBody()).build()
            }.build()
        val tool = WebSearchNativeTool(http, tavilyKey = { "synthetic-key" }, exaKey = { "synthetic-key" })
    }
}
