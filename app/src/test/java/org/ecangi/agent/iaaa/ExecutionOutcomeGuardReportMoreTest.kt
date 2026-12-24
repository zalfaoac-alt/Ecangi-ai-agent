package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.GuardFixtures.envelope
import org.ecangi.agent.iaaa.GuardFixtures.rec
import org.ecangi.agent.iaaa.GuardFixtures.text
import org.ecangi.agent.iaaa.execution.StepVerifier.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExecutionOutcomeGuardReportMoreTest {
    @Test fun aPartialResultIsReportedAsIncompleteInThreeLanguages() {
        val records = listOf(rec("open_app", true, "{}", Status.PARTIAL))
        assertEquals("⚠️ Execution incomplete.\nOpen app: Only partly done.\nAsk again if you want it.",
            text(records, "Open the app"))
        assertTrue(text(records, "اكتب الملف").startsWith("⚠️ لم يكتمل التنفيذ."))
        assertTrue(text(records, "Ouvre le fichier pour moi").contains("Fait en partie seulement."))
    }

    @Test fun anUnconfirmedActionReplacesTheModelTextWithoutAWarningHeader() {
        val records = listOf(rec("open_app", true, "{}", Status.UNCONFIRMED))
        assertEquals("Open app: I could not confirm the result; check before retrying.",
            text(records, "Open the app"))
    }

    @Test fun aDeclinedActionSaysSoAndOffersNoRetry() {
        val records = listOf(rec("save_to_file", false, "DENIED_BY_OWNER"))
        assertEquals("✋ You declined, so nothing was done.\nSave file: You declined this action.",
            text(records, "Save the file"))
    }

    @Test fun anOversizedApprovalPreviewAsksForShorterContent() {
        val records = listOf(rec("save_to_file", false, "APPROVAL_PREVIEW_TOO_LARGE"))
        val shown = text(records, "Save the file")
        assertTrue(shown, shown.startsWith("⚠️ Execution failed."))
        assertTrue(shown, shown.contains("Not done: the content is too long to show you in full."))
        assertTrue(shown, shown.endsWith("Ask again if you want it."))
    }

    @Test fun aKnownFailureCodeGetsItsOwnExplanation() {
        val known = rec("open_app", false, """{"error":{"code":"NOT_FOUND"}}""")
        assertTrue(text(listOf(known), "Open the app").contains("No app with that name is installed"))
        val unknown = rec("open_app", false, "TOOL_FAILED:Boom")
        assertTrue(text(listOf(unknown), "Open the app").contains("Open app: Failed; nothing was done."))
        val whatsapp = rec("compose_message", false, """{"error":{"code":"WHATSAPP_NOT_INSTALLED"}}""")
        assertTrue(text(listOf(whatsapp), "Write a message").contains("WhatsApp is not installed; nothing was sent."))
    }

    @Test fun aRefusedCallThatALaterCallRepeatedSuccessfullyIsNotReported() {
        val refused = rec("save_to_file", false, """{"status":"error","reason":"busy"}""").copy(id = "first")
        val done = rec("save_to_file", true, "{}", Status.VERIFIED).copy(id = "second")
        assertEquals("model prose", text(listOf(refused, done), "Save the file"))
        val shown = text(listOf(refused), "Save the file")
        assertTrue(shown, shown.startsWith("⚠️ Execution failed."))
    }

    @Test fun anActionClaimedWithoutARecordIsReportedNotDone() {
        val shown = envelope(emptyList(), "Open the app", listOf("open_app"), "I opened it.")
        assertEquals("⚠️ Nothing that was asked was done.\nOpen app: Not done.\nAsk again if you want it.", shown)
        assertFalse(shown.contains("I opened it."))
        val french = envelope(emptyList(), "Ouvre l’application pour moi", listOf("open_app"))
        assertTrue(french, french.startsWith("⚠️ Rien de ce qui était demandé n’a été fait."))
        assertTrue(french, french.contains("Non exécuté."))
        assertTrue(french, french.endsWith("Redemandez-le si vous voulez."))
    }

    @Test fun arabicClaimsWithoutRecordsNameTheToolOnlyWhenItIsKnown() {
        val connector = envelope(emptyList(), "اكتب الرسالة", listOf("composio_execute"))
        assertTrue(connector, connector.startsWith("⚠️ ") && connector.contains("كومبوزيو"))
        assertEquals(1, connector.lines().size)
        val unknown = envelope(emptyList(), "اكتب الرسالة", listOf("weird_tool"))
        assertTrue(unknown, unknown.startsWith("⚠️ ") && unknown.contains("لا أستطيع"))
        assertFalse(unknown.contains("كومبوزيو"))
        val both = envelope(emptyList(), "اكتب الرسالة", listOf("composio_execute", "weird_tool", "weird_tool"))
        assertEquals(2, both.lines().size)
        val known = envelope(emptyList(), "اكتب الرسالة", listOf("open_app"))
        assertTrue(known, known.startsWith("⚠️ لم يُنفَّذ شيء مما طُلب."))
        assertTrue(known, known.contains("فتح تطبيق: لم يُنفَّذ."))
    }

    @Test fun aClaimBackedByARecordIsNotReportedMissing() {
        val record = rec("open_app", true, "{}", Status.VERIFIED)
        assertEquals("model prose", envelope(listOf(record), "Open the app", listOf("open_app")))
        val shown = envelope(listOf(record), "Open the app", listOf("open_app", "dial"))
        assertTrue(shown, shown.contains("Open app: Done."))
        assertTrue(shown, shown.contains("Open dialer: Not done."))
    }

    @Test fun anEnvelopeWithoutAnswerTextStillCarriesTheReport() {
        val raw = """{"mode":"chat","answer":"","citations":[],"claimed_actions":["open_app"]}"""
        val out = ExecutionOutcomeGuard.apply(AgentAnswer(raw, emptyList(), 1), emptyList(), emptyList(),
            "Open the app", true)
        assertTrue(out.text, out.text.contains("Nothing that was asked was done."))
        val plain = ExecutionOutcomeGuard.apply(AgentAnswer("hello", emptyList(), 1), emptyList(), emptyList(),
            "Open the app", true)
        assertEquals("hello", plain.text)
    }
}
