package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.GuardFixtures.rec
import org.ecangi.agent.iaaa.GuardFixtures.text
import org.ecangi.agent.iaaa.phone.PhoneLaunchReceipt
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExecutionOutcomeGuardConnectorMoreTest {
    private fun connector(app: String, slug: String): JSONObject = JSONObject().put("slug", slug)
        .put("toolkit", app).put("success", true).put("result_type", "completed")

    private fun composio(receipt: JSONObject) = rec("composio_execute", true, receipt.toString())

    @Test fun aCompletedExternalActionIsReportedAsClaimedNotVerified() {
        val record = composio(connector("slack", "SLACK_POST"))
        assertEquals("slack SLACK_POST: The app reported completion.", text(listOf(record), "Post it"))
    }

    @Test fun aReportedChargeIsShownWithOrWithoutAnAmount() {
        val priced = connector("slack", "SLACK_POST")
            .put("instant_charge", JSONObject().put("amount", "0.01").put("currency", "USD"))
        assertEquals("slack SLACK_POST: The app reported completion. Reported charge: 0.01 USD.",
            text(listOf(composio(priced)), "Post it"))
        val unpriced = connector("slack", "SLACK_POST").put("instant_charge", JSONObject().put("currency", "USD"))
        assertEquals("slack SLACK_POST: The app reported completion. A charge was reported without a confirmed amount.",
            text(listOf(composio(unpriced)), "Post it"))
    }

    @Test fun anUnknownExternalOutcomeTellsTheOwnerToCheckBeforeRetrying() {
        val unknown = connector("slack", "SLACK_POST").put("result_type", "OUTCOME_UNKNOWN")
        assertEquals("slack SLACK_POST: Outcome unknown. Check before retrying.",
            text(listOf(composio(unknown)), "Post it"))
    }

    @Test fun aFailedExternalActionNamesTheErrorCodeAndOffersNoRetryLine() {
        val failed = rec("composio_execute", false, """{"success":false,"error":{"code":"PROVIDER"}}""")
        assertEquals("⚠️ Execution failed.\nComposio PROVIDER: The app did not report completion.",
            text(listOf(failed), "Post it"))
    }

    @Test fun aReadFromAnotherAppIsShownNativelyWithTheLimitNote() {
        val withData = connector("slack", "SLACK_LIST").put("read_only", true).put("data", JSONObject().put("a", 1))
        assertEquals("From slack", text(listOf(composio(withData)), "List them"))
        val omitted = connector("slack", "SLACK_LIST").put("read_only", true).put("data_omitted", true)
        assertEquals("From slack\nThe result exceeds the display limit. Ask for fewer items.",
            text(listOf(composio(omitted)), "List them"))
        val empty = connector("slack", "SLACK_LIST").put("read_only", true)
        assertEquals("From slack\nThe app returned no data to display.", text(listOf(composio(empty)), "List them"))
    }

    @Test fun aGmailReadWithDataKeepsTheModelsSummaryBelowTheSourceLine() {
        val withData = connector("gmail", "GMAIL_FETCH_EMAILS").put("read_only", true)
            .put("data", JSONObject().put("count", 2))
        assertEquals("From Gmail\n\nThe summary.", text(listOf(composio(withData)), "Read my mail", "The summary."))
        val omitted = connector("gmail", "GMAIL_FETCH_EMAILS").put("read_only", true).put("data_omitted", true)
        assertEquals("From Gmail\nThe result exceeds the display limit. Ask for fewer items.",
            text(listOf(composio(omitted)), "Read my mail", "The summary."))
    }

    @Test fun phoneHandOffsAreDescribedByWhatAndroidShowed() {
        val cases = listOf(
            listOf("open_app", "app", "true", "Open app", "The app appeared on screen."),
            listOf("open_app", "app", "false", "Open app", "Asked Android to open the app but it did not appear."),
            listOf("dial", "dialer", "true", "Open dialer", "The dialer is open; Eagle did not place the call."),
            listOf("dial", "dialer", "false", "Open dialer",
                "Asked for the dialer but it did not appear; no call was placed."),
            listOf("navigate", "maps", "true", "Open navigation", "The app appeared on screen."),
            listOf("add_calendar_event", "calendar event", "true", "Add calendar event",
                "The calendar opened; save the event there."),
            listOf("add_calendar_event", "calendar event", "false", "Add calendar event",
                "Asked for the calendar but it did not appear."))
        for (case in cases) {
            val (tool, target, seen) = case
            val title = case[3]
            val detail = case[4]
            val record = rec(tool, true, PhoneLaunchReceipt.create(target, seen.toBoolean()))
            assertEquals(tool, "$title: $detail", text(listOf(record), "Do it now"))
        }
    }

    @Test fun clockAndMessageHandOffsMentionTheirTarget() {
        val cases = listOf(
            listOf("set_alarm", "alarm 07:30", "true", "The clock opened to set the alarm for 07:30."),
            listOf("set_alarm", "alarm 07:30", "false",
                "Asked for a 07:30 alarm but the clock did not appear; please check."),
            listOf("set_timer", "timer 300s", "true", "The clock opened to start a 300s timer."),
            listOf("set_timer", "timer 300s", "false",
                "Asked for a 300s timer but the clock did not appear; please check."),
            listOf("compose_message", "SMS", "true",
                "The app is open with the message ready; sending is up to you, Eagle sent nothing."),
            listOf("compose_message", "SMS", "false",
                "Asked Android to open the app but it did not appear; nothing was sent."))
        for (case in cases) {
            val (tool, target, seen) = case
            val detail = case[3]
            val shown = text(listOf(rec(tool, true, PhoneLaunchReceipt.create(target, seen.toBoolean()))), "Do it now")
            assertTrue(tool, shown.endsWith(": $detail"))
        }
    }

    private fun reminder(warning: Boolean): ToolExecutionRecord {
        val receipt = JSONObject().put("receipt", "schedule-local-state-v1").put("operation", "remind_at")
            .put("id", "fixture-reminder").put("enabled", true).put("daily", false)
            .put("time", "2026-12-10T17:04").put("days", "")
            .put("instruction_hash", FileWriteProof.digest("Test reminder".toByteArray(Charsets.UTF_8)))
            .put("delivery_verified", false).put("requested_in_minutes", 5)
            .put("device_time", "2026-12-10T16:59+02:00[Asia/Beirut]")
        if (warning) receipt.put("warning", "notifications are off")
        return rec("remind_at", true, receipt.toString())
    }

    @Test fun aRecordedReminderIsReportedInTheOwnersLanguage() {
        assertEquals("⏰ Reminder set for 17:04 (2026-12-10).", text(listOf(reminder(false)), "Remind me in 5 minutes"))
        assertEquals("⏰ Rappel enregistré pour 17:04 (2026-12-10).",
            text(listOf(reminder(false)), "Rappelle-moi dans cinq minutes pour le thé"))
        assertEquals("⏰ Reminder set for 17:04 (2026-12-10). Allow Eagle's notifications so it reaches you.",
            text(listOf(reminder(true)), "Remind me in 5 minutes"))
    }
}
