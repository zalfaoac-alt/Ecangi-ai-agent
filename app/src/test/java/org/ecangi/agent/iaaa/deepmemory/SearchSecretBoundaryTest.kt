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

    private suspend fun assertSearch(input: String, expected: String, secret: String? = null) {
        val fake = FakeSearch()
        val answer = JSONObject(fake.tool.execute(JSONObject().put("query", input)))
        assertEquals(listOf("api.tavily.com", "api.exa.ai", "html.duckduckgo.com", "en.wikipedia.org"),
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
                    "en.wikipedia.org" -> checkNotNull(request.url.queryParameter("srsearch"))
                    else -> throw AssertionError("Unexpected fake search provider")
                }
                queries.add(host to query)
                val success = host == "en.wikipedia.org"
                val body = if (success)
                    """{"query":{"search":[{"title":"Weather","pageid":1,"snippet":"Fixture"}]}}""" else "fixture fallback"
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(if (success) 200 else 403).message("fixture").body(body.toResponseBody()).build()
            }.build()
        val tool = WebSearchNativeTool(http, tavilyKey = { "synthetic-key" }, exaKey = { "synthetic-key" })
    }
}
