package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.governance.ActionGate
import org.ecangi.agent.iaaa.governance.ApprovalPolicy
import org.ecangi.agent.iaaa.governance.ResultPrivacy
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.NOW
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.TODAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.row
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitmentModuleTest {
    private val events = mutableListOf<String>()
    private val decisions = mutableListOf<CommitmentOwner.Decision>()
    private val module = CommitmentModule({ events += "on" }, { events += "off" },
        { CommitmentAnswers.Register(listOf(row("a1", due = TODAY)), emptyList(), CommitmentState(), NOW) },
        { id, decision -> decisions += decision; id == "a1" })

    private fun call(name: String, arguments: String) = runBlocking {
        JSONObject(module.tools.single { it.definition.name == name }.execute(JSONObject(arguments)))
    }

    @Test fun theChatAnswersFromTheRegister() {
        val answer = call(CommitmentModule.QUERY, """{"view":"today"}""")
        assertEquals("a1", answer.getJSONArray("commitments").getJSONObject(0).getString("id"))
        assertFalse(call(CommitmentModule.QUERY, """{"view":"PERSON"}""").getBoolean("success"))
        assertFalse(call(CommitmentModule.QUERY, """{"view":"EVERYTHING"}""").getBoolean("success"))
        assertEquals(1, call(CommitmentModule.QUERY, """{"view":"PERSON","person":"dana"}""").getInt("count"))
    }

    @Test fun aDecisionNeedsAKnownActionADateWhenItMovesAndARealId() {
        assertTrue(call(CommitmentModule.DECIDE, """{"id":"a1","action":"DONE"}""").getBoolean("success"))
        assertTrue(call(CommitmentModule.DECIDE,
            """{"id":"a1","action":"NEW_DATE","due":"2026-12-30"}""").getBoolean("success"))
        assertTrue(call(CommitmentModule.DECIDE,
            """{"id":"a1","action":"SNOOZE","days":900}""").getBoolean("success"))
        assertEquals(60, decisions.last().snoozeDays)
        assertFalse(call(CommitmentModule.DECIDE, """{"id":"a1","action":"NEW_DATE"}""").getBoolean("success"))
        assertFalse(call(CommitmentModule.DECIDE,
            """{"id":"a1","action":"NEW_DATE","due":"soon"}""").getBoolean("success"))
        assertFalse(call(CommitmentModule.DECIDE, """{"id":"a1","action":"PAY"}""").getBoolean("success"))
        assertFalse(call(CommitmentModule.DECIDE, """{"id":"zz","action":"DONE"}""").getBoolean("success"))
    }

    @Test fun itStartsAndStopsWithItsSwitchAndHasNoToolThatSends() {
        module.start()
        module.stop()
        assertEquals(listOf("on", "off"), events)
        assertEquals(CommitmentModule.TAG, module.workTag)
        assertEquals(setOf(CommitmentModule.QUERY, CommitmentModule.DECIDE), module.toolPermissions.keys)
    }

    @Test fun aPageOrMessageCanNeitherReadNorDecide() {
        assertEquals(ActionGate.Category.PRIVATE_READ, ActionGate.categoryOf(CommitmentModule.QUERY))
        val unattended = ActionGate.Request(CommitmentModule.DECIDE, "done", "", attended = false, stopped = false)
        assertFalse(ActionGate.decide(unattended).allowed)
        assertTrue("after outside content he is asked first", ApprovalPolicy.asksFirst(CommitmentModule.DECIDE, true))
        assertFalse(ApprovalPolicy.asksFirst(CommitmentModule.DECIDE, false))
        assertTrue(CommitmentModule.QUERY in ApprovalPolicy.OUTSIDE_CONTENT_TOOLS)
        assertTrue(ResultPrivacy.mayHoldPrivate(CommitmentModule.QUERY))
    }
}
