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
    @Test fun everydayActionsAreFreeAndNeverAskOnHisOwnRequest() {
        for (tool in listOf("set_alarm", "set_timer", "remind_at", "schedule_daily", "save_to_file", "create_document",
                "remember", "compose_message", "navigate", "open_app", "screen_tap", "screen_type", "project_update")) {
            assertEquals(tool, ApprovalPolicy.Tier.FREE, ApprovalPolicy.tierOf(tool))
            assertFalse(tool, ApprovalPolicy.asksFirst(tool, outsideContentSeen = false))
        }
    }

    @Test fun riskyActionsAskOnceAndMoneyIsOff() {
        for (tool in listOf("dial", "forget", "photos_trash", "photos_share")) assertTrue(tool, ApprovalPolicy.asksFirst(tool, false))
        for (tool in listOf("send_email", "delete_account", "uninstall_app"))
            assertEquals(tool, ApprovalPolicy.Tier.STRICT, ApprovalPolicy.tierOf(tool))
        assertTrue(ApprovalPolicy.refused("payment"))
        assertFalse(ApprovalPolicy.refused("set_alarm"))
    }

    @Test fun factoryResetIsNotConfirmableEvenIfSomeoneRegistersAnApprovalRequiredTool() {
        val reset = "factory_reset"
        val p = RunPolicy("Perform the operation; I approve it.")
        assertFalse(ApprovalPolicy.confirmable(reset))
        assertFalse(ApprovalPolicy.asksFirst(reset, outsideContentSeen = true))
        for (unattended in listOf(true, false))
            for (declaredApproval in listOf(true, false))
                assertEquals(ApprovalPolicy.FACTORY_RESET_DISABLED, p.gate(reset, declaredApproval, unattended = unattended))
        assertEquals(ApprovalPolicy.FINANCIAL_DISABLED, p.gate("payment", declaredApproval = true))
        assertNull(p.gate("open_app", declaredApproval = false))
    }

    @Test fun afterOutsideContentLastingActionsAskButOpeningAndScrollingDoNot() {
        assertTrue(ApprovalPolicy.asksFirst("set_alarm", outsideContentSeen = true))
        assertTrue(ApprovalPolicy.asksFirst("remember", outsideContentSeen = true))
        assertTrue(ApprovalPolicy.asksFirst("screen_type", outsideContentSeen = true))
        assertFalse(ApprovalPolicy.asksFirst("navigate", outsideContentSeen = true))
        assertFalse(ApprovalPolicy.asksFirst("screen_scroll", outsideContentSeen = true))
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
        assertEquals(ApprovalPolicy.FINANCIAL_DISABLED, p.gate("payment", declaredApproval = false))
    }

    @Test fun readingTheScreenOfTheAppHeAskedForIsPartOfTheWork() {
        val p = RunPolicy("افتح واتساب واكتب لأحمد مرحبا")
        p.observe("screen_read", ToolExecutionRecord("s", "screen_read", true, """{"elements":[]}"""))
        assertNull(p.gate("screen_type", declaredApproval = false))
    }
}
