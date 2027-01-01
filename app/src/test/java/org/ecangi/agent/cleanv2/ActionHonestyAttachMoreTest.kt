package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.HonestyFixtures.composio
import org.ecangi.agent.cleanv2.HonestyFixtures.english
import org.ecangi.agent.cleanv2.HonestyFixtures.receipt
import org.ecangi.agent.cleanv2.HonestyFixtures.reply
import org.ecangi.agent.iaaa.GuardFixtures.rec
import org.ecangi.agent.iaaa.composio.GmailReadSummary
import org.ecangi.agent.iaaa.execution.StepVerifier.Status
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionHonestyAttachMoreTest {
    @Test fun withoutRecordsTheReplyIsReturnedUnchanged() {
        val original = reply("Hello there")
        assertSame(original, ActionHonesty.attach(original, emptyList(), "Hello"))
    }

    @Test fun aReadFromAnotherAppShowsItsDataBelowTheSourceLine() = english {
        val data = receipt("slack", "SLACK_LIST").put("data", JSONObject().put("title", "Plan").put("user_name", "Ana"))
        val out = ActionHonesty.attach(reply("model text"), listOf(composio(data)), "List them")
        assertEquals("From slack\nTitle: Plan\nuser name: Ana", out.message.content)
        assertNull(out.message.verification)
        assertNull(out.message.unverifiedLabel)
        assertNull(out.cited)
    }

    @Test fun anOpenedGmailMessageIsLabelledAndKeptOutOfMemory() {
        val data = receipt("gmail", GmailReadSummary.MESSAGE_SLUG).put("data", JSONObject().put("subject", "Hi"))
        val out = ActionHonesty.attach(reply("model text"), listOf(composio(data)), "Open the mail")
        assertEquals("From Gmail\n\nmodel text", out.message.content)
        assertTrue(out.message.localConnectorResult)
        assertTrue(out.message.rawReply.orEmpty().contains("gmail_listed_messages"))
    }

    @Test fun aConnectionLinkNoticeIsShownInsteadOfTheModelText() = english {
        val link = JSONObject().put("success", true).put("toolkit", "slack")
            .put("status", "pending_owner_connection").put("connection_ready_in_settings", true)
        val out = ActionHonesty.attach(reply("model text"), listOf(rec("composio_connect", true, link.toString())),
            "Connect slack")
        assertEquals("Tap Connect slack to finish linking.", out.message.content)
    }

    @Test fun aSearchNoticeIsPrefixedWhenOtherToolsAlsoSucceeded() = english {
        val search = JSONObject().put("success", true).put("tools", org.json.JSONArray()
            .put(JSONObject().put("toolkit", "slack").put("connection_status", "connected")))
        val records = listOf(rec("composio_search", true, search.toString()), rec("get_time", true, "{}"))
        val out = ActionHonesty.attach(reply("model text"), records, "Find a slack tool")
        assertEquals("slack is connected and Composio found tools for it.\n\nmodel text", out.message.content)
    }

    @Test fun aFailedConnectionExplainsWhy() = english {
        val failed = JSONObject().put("success", false).put("toolkit", "slack")
            .put("error", JSONObject().put("code", "AUTH"))
        val out = ActionHonesty.attach(reply("model text"), listOf(rec("composio_connect", false, failed.toString())),
            "Connect slack")
        assertTrue(out.message.content, out.message.content.startsWith("Could not connect slack"))
        assertTrue(out.message.content, out.message.content.contains("authentication failed"))
        assertFalse(out.message.content.contains("model text"))
    }

    @Test fun anAlreadyAttemptedLinkLeavesTheReplyAlone() = english {
        val link = JSONObject().put("success", false).put("error", JSONObject().put("code", "LINK_ALREADY_ATTEMPTED"))
        val original = reply("model text")
        val out = ActionHonesty.attach(original, listOf(rec("composio_connect", false, link.toString())), "Connect")
        assertEquals("model text", out.message.content)
    }

    @Test fun savedFilesTravelWithTheReplyAndRecordIdsAreRemoved() {
        val saved = rec("save_to_file", true,
            """{"saved":true,"filename":"n.pdf","bytes":9,"readBack":true}""", Status.VERIFIED)
        val content = "Saved (id 0256957f-58e6-4e42-8f50-1d69f801ad3e) done."
        val out = ActionHonesty.withOutputs(reply(content), listOf(saved))
        assertEquals(listOf("agent_outputs/n.pdf"), out.message.outputs)
        assertEquals("Saved done.", out.message.content)
    }

    @Test fun squareBracketsAndTrailingSpacesAroundRemovedIdsAreTidied() {
        assertEquals("Saved ok.", ActionHonesty.withoutIds("Saved [ref 0256957f-58e6-4e42-8f50-1d69f801ad3e] ok."))
        assertEquals("Done.", ActionHonesty.withoutIds("Done (record:abcdef12) ."))
        assertEquals("see summary:abcdef12x", ActionHonesty.withoutIds("see summary:abcdef12x"))
        assertEquals("No ids here.", ActionHonesty.withoutIds("No ids here."))
    }
}
