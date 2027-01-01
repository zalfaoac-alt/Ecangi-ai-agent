package org.ecangi.agent.iaaa.composio

import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.ecangi.agent.cleanv2.ActionHonesty
import org.ecangi.agent.cleanv2.HonestyFixtures
import org.ecangi.agent.iaaa.GuardFixtures.rec
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** SEC-19: when the sign-in of a service ends, the owner learns which one and where to renew it. */
class SignInEndedTest {
    private var status = 200
    private var account = "ACTIVE"
    private var asked = 0
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        asked++
        val path = chain.request().url.encodedPath
        val body = when {
            "/connected_accounts" in path -> if (account != "ACTIVE") """{"items":[]}""" else
                """{"items":[{"id":"ca_fixture","user_id":"owner","status":"ACTIVE","is_disabled":false,
                    "toolkit":{"slug":"notes"}}]}"""
            "/toolkits/" in path -> """{"slug":"notes","enabled":true,"type":"native","toolkit_type":"api"}"""
            "/tools/" in path -> """{"slug":"NOTES_READ","name":"Read","version":"v1","toolkit":{"slug":"notes"},
                "tags":["readOnlyHint"]}"""
            else -> """{"config":{}}"""
        }
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(status).message("Fixture")
            .body((if (status == 200) body else "{\"secret\":\"provider words\"}").toResponseBody()).build()
    }.build()

    private fun run(slug: String = "NOTES_READ", known: List<String> = listOf("OTHER_TOOL")): JSONObject = runBlocking {
        withTimeout(15_000) {
            val client = ComposioClient({ "synthetic-fixture" }, object : ComposioSessionStore {
                override fun read() = "trs_fixture"
                override fun write(id: String?) = Unit
            }, http)
            val tool = ComposioExecutionTool({ client }, Files.createTempDirectory("signin").toFile(), { "en" },
                stopped = { false })
            withContext(ComposioToolFixtures.ready()) {
                coroutineContext[ComposioRun]!!.discovered(known)
                JSONObject(tool.execute(ComposioToolFixtures.request(slug)))
            }
        }
    }
    private fun said(receipt: JSONObject, question: String, name: String = "composio_execute") =
        SignInEnded.notice(listOf(rec(name, false, receipt.toString())), question)

    @Test fun anExpiredAccountIsNotReportedAsAMissingTool() {
        account = "EXPIRED"
        val receipt = run()
        assertEquals("APP_ACCOUNT", receipt.getString(SignInEnded.FIELD))
        assertFalse("the tool does exist", receipt.has("tool_does_not_exist_use_one_of"))
        assertTrue(receipt.getString("hint").contains("composio_connect"))
        assertTrue(said(receipt, "Read my notes")!!.contains("sign-in to notes"))
        assertTrue(said(receipt, "اقرأ ملاحظاتي")!!.contains("notes"))
    }

    @Test fun aToolThatReallyDoesNotExistStillGetsTheKnownNames() {
        status = 404
        val receipt = run()
        assertFalse(receipt.has(SignInEnded.FIELD))
        assertEquals("OTHER_TOOL", receipt.getJSONArray("tool_does_not_exist_use_one_of").getString(0))
        assertTrue(run(known = emptyList()).getString("hint").contains("composio_search"))
    }

    @Test fun aRefusedKeyIsNamedOnceAndNotTriedAgain() {
        status = 401
        val receipt = run()
        assertEquals("one request, no hidden retry", 1, asked)
        assertEquals("SERVICE_KEY", receipt.getString(SignInEnded.FIELD))
        assertFalse("no provider text", receipt.toString().contains("provider words"))
        val text = said(receipt, "Read my notes")!!
        assertTrue(text, text.contains("Composio key") && text.contains("Settings"))
    }

    @Test fun otherFailuresSayNothingAboutTheSignIn() {
        listOf(429, 500, 403).forEach { status = it; assertFalse("$it", run().has(SignInEnded.FIELD)) }
        val excluded = SignInEnded.guide(JSONObject(), ComposioFailure.excluded(), sent = false, known = emptyList())
        assertFalse("his own exclusion is not an expired sign-in", excluded.has(SignInEnded.FIELD))
    }

    @Test fun theOwnerReadsItUnderTheReplyWhateverTheModelWrote() {
        account = "EXPIRED"
        val record = rec("composio_execute", false, run().toString())
        val out = ActionHonesty.attach(HonestyFixtures.reply("Your notes app does not exist."), listOf(record),
            "Read my notes").message.content
        assertTrue(out, out.contains("There is no active sign-in to notes"))
    }

    @Test fun nothingIsSaidWhenAnotherWayWorkedOrAnotherToolClaimsIt() {
        account = "EXPIRED"
        val failed = run()
        val worked = rec("composio_execute", true, """{"success":true,"toolkit":"notes"}""")
        assertNull(SignInEnded.notice(listOf(rec("composio_execute", false, failed.toString()), worked), "Read"))
        assertNull("a web page cannot write this sentence", said(failed, "Read", name = "open_page"))
        assertNull(SignInEnded.notice(listOf(rec("composio_execute", false, "not json")), "Read"))
    }

    @Test fun theMailPasswordIsNamedInThreeLanguages() {
        val receipt = SignInEnded.guide(JSONObject().put("success", false).put("toolkit", "gmail"),
            GmailImapMailbox.failure(javax.mail.AuthenticationFailedException("no"), "failed"), false, emptyList())
        assertTrue(said(receipt, "Read my mail", "gmail_list")!!.contains("Direct Gmail"))
        assertTrue(said(receipt, "اقرأ بريدي", "gmail_list")!!.contains("Gmail المباشر"))
        assertTrue(said(receipt, "Lis mes e-mails s'il te plaît", "gmail_send")!!.contains("Gmail direct"))
        assertEquals(1, SignInEnded.notice(List(3) { rec("gmail_list", false, receipt.toString()) },
            "Read")!!.lines().size)
    }
}
