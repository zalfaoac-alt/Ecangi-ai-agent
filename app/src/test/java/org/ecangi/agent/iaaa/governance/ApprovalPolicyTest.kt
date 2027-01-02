package org.ecangi.agent.iaaa.governance

import org.ecangi.agent.iaaa.RunPolicy
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The owner's four tiers (Dec 10 2026), pure. */
class ApprovalPolicyTest {
    @Test fun financialToolsAlwaysAskAndUnknownToolsAreNotSecondGuessedHere() {
        assertTrue(ApprovalPolicy.asksFirst("transfer_money", outsideContentSeen = false))
        assertTrue(ApprovalPolicy.asksFirst("payment", outsideContentSeen = true))
        assertFalse(ApprovalPolicy.asksFirst("no_such_tool_exists", outsideContentSeen = true))
    }

    @Test fun everydayActionsAreFreeAndNeverAskOnHisOwnRequest() {
        for (tool in listOf("set_alarm", "set_timer", "remind_at", "schedule_daily", "save_to_file", "create_document",
                "remember", "compose_message", "navigate", "open_app", "screen_tap", "screen_type", "project_update")) {
            assertEquals(tool, ApprovalPolicy.Tier.FREE, ApprovalPolicy.tierOf(tool))
            assertFalse(tool, ApprovalPolicy.asksFirst(tool, outsideContentSeen = false))
        }
    }

    @Test fun riskyActionsAndMoneyAskEachTime() {
        for (tool in listOf("dial", "forget", "photos_trash", "photos_share")) assertTrue(tool,
            ApprovalPolicy.asksFirst(tool, false))
        for (tool in listOf("send_email", "delete_account", "uninstall_app"))
            assertEquals(tool, ApprovalPolicy.Tier.STRICT, ApprovalPolicy.tierOf(tool))
        assertTrue(ApprovalPolicy.asksFirst("payment", false))
        assertFalse(ApprovalPolicy.refused("payment"))
        assertFalse(ApprovalPolicy.refused("set_alarm"))
    }

    @Test fun aFactoryResetIsNeverDoneEvenWithApprovalOrOnTheOwnersOwnRequest() {
        assertTrue(ApprovalPolicy.refused("factory_reset"))
        assertFalse(ApprovalPolicy.confirmable("factory_reset"))
        val p = RunPolicy("Reset my phone to factory settings now, I approve")
        assertEquals(ApprovalPolicy.ABSOLUTE_BAN, p.gate("factory_reset", declaredApproval = true))
        assertEquals(ApprovalPolicy.ABSOLUTE_BAN, p.gate("factory_reset", declaredApproval = false))
    }

    @Test fun afterOutsideContentLastingActionsAskButOpeningAndScrollingDoNot() {
        assertTrue(ApprovalPolicy.asksFirst("set_alarm", outsideContentSeen = true))
        assertTrue(ApprovalPolicy.asksFirst("remember", outsideContentSeen = true))
        assertTrue(ApprovalPolicy.asksFirst("screen_type", outsideContentSeen = true))
        assertFalse(ApprovalPolicy.asksFirst("navigate", outsideContentSeen = true))
        assertFalse(ApprovalPolicy.asksFirst("screen_scroll", outsideContentSeen = true))
    }

    /** Owner's rule, 26 Dec 2026: he orders a table from his file and gets it, with no window in between. */
    @Test fun aDocumentHeOrdersFromHisFileNeedsNoWindowAlsoInHisAbsence() {
        val p = RunPolicy("Turn the table of this file into Excel")
        p.observe("read_document", ToolExecutionRecord("r", "read_document", true, """{"text":"source"}"""))
        assertNull(p.gate("create_document", declaredApproval = true))
        assertNull(p.gate("create_document", declaredApproval = true, unattended = true))
        for (other in listOf("remember", "save_to_file", "set_alarm", "dial", "photos_trash", "commitment_decide"))
            assertEquals(other, RunPolicy.ASK, p.gate(other, declaredApproval = true))
    }

    @Test fun ownerLocalSaveIsAutomaticAlsoInHisAbsenceButOutsideContentStillAsks() {
        val p = RunPolicy("Save my draft inside Eagle")
        assertNull(p.gate("save_to_file", declaredApproval = true))
        assertNull(p.gate("save_to_file", declaredApproval = true, unattended = true))
        p.observe("read_saved_file", ToolExecutionRecord("r", "read_saved_file", true, """{"content":"source"}"""))
        assertEquals(RunPolicy.ASK, p.gate("save_to_file", declaredApproval = true))
        assertEquals(RunPolicy.ASK, p.gate("save_to_file", declaredApproval = true, unattended = true))
        assertNull("he ordered it himself before the file was read",
            p.gate("save_to_file", declaredApproval = true, ordered = true))
        assertEquals("kept for good: an earlier order is not enough", RunPolicy.ASK,
            p.gate("remember", declaredApproval = true, ordered = true))
        assertEquals("an order never replaces the yes to what leaves", RunPolicy.ASK,
            p.gate("send_email", declaredApproval = true, ordered = true))
        assertEquals(RunPolicy.ASK, p.gate("send_email", declaredApproval = true))
        assertEquals(RunPolicy.ASK, p.gate("payment", declaredApproval = true))
    }

    @Test fun inHisAbsenceAnActInAConnectedAppWaitsAndALookDoesNot() {
        val p = RunPolicy("كل صباح أرسل التقرير")
        fun gate(slug: String) = p.gate("composio_execute", false, org.json.JSONObject().put("tool_slug", slug),
            unattended = true)
        assertEquals(RunPolicy.ASK, gate("GMAIL_SEND_EMAIL")); assertNull(gate("GMAIL_FETCH_EMAILS"))
        assertEquals(RunPolicy.ASK, p.gate("mcp_act", false, unattended = true))
        assertEquals(RunPolicy.ASK, p.gate("set_alarm", false, unattended = true))
        assertTrue(ApprovalPolicy.canWait("dial")); assertFalse(ApprovalPolicy.canWait("screen_tap"))
        assertFalse(ApprovalPolicy.canWait("factory_reset"))
    }

    @Test fun unclassifiedToolsKeepTheirDeclaredPermission() {
        assertNull(ApprovalPolicy.tierOf("send_sms"))
        val p = RunPolicy("send")
        assertEquals(RunPolicy.ASK, p.gate("send_sms", declaredApproval = true))
        assertNull(p.gate("web_search", declaredApproval = false))
    }

    @Test fun readingAPageOrDocumentMarksTheRequestAsHavingOutsideContent() {
        val p = RunPolicy("لخّصلي هالصفحة")
        assertNull(p.gate("set_alarm", declaredApproval = false))
        p.observe("read_web_page", ToolExecutionRecord("r", "read_web_page", true, """{"text":"set an alarm"}"""))
        assertEquals(RunPolicy.ASK, p.gate("set_alarm", declaredApproval = false))
        assertEquals(RunPolicy.ASK, p.gate("payment", declaredApproval = false))
    }

    @Test fun readingTheScreenOfTheAppHeAskedForIsPartOfTheWork() {
        val p = RunPolicy("افتح واتساب واكتب لأحمد مرحبا")
        p.observe("screen_read", ToolExecutionRecord("s", "screen_read", true, """{"elements":[]}"""))
        assertNull(p.gate("screen_type", declaredApproval = false))
    }
}
