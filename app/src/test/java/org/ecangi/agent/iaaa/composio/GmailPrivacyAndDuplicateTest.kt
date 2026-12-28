package org.ecangi.agent.iaaa.composio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test

class GmailPrivacyAndDuplicateTest {
    @Test fun cardNumbersAndVerificationCodesAreHiddenButOrdinaryNumbersStay() {
        val masked = GmailPrivacyMask.mask("Card 4111 1111 1111 1111 expires soon. Your verification code is 482913.")
        assertFalse(masked.contains("4111"))
        assertFalse(masked.contains("482913"))
        assertTrue(masked.contains("[card number hidden]"))
        assertTrue(masked.contains("[code hidden]"))
        val plain = "Meeting on 12 December at 17:30, room 204, phone 03123456."
        assertEquals(plain, GmailPrivacyMask.mask(plain))
        assertTrue(GmailPrivacyMask.mask("رمز التحقق 123456").contains("[code hidden]"))
        assertTrue(GmailPrivacyMask.mask("Votre code : 7788").contains("[code hidden]"))
    }

    @Test fun compactMailReceiptsDoNotExposeOpaqueCredentialsInNamesOrBody() {
        val fixture = "SYNTHETIC_MAIL_SECRET_7291"
        val sender = "ghp_SYNTHETIC_SENDER_abcdefghijk"
        val row = JSONObject().put("id", "abcdef12").put("sender", sender + " <a@example.test>")
            .put("subject", "ordinary report").put("messageText", "ordinary content client_secret: $fixture")
            .put("to", "Contact <b@example.test>")
        val shown = GmailReadSummary.compactMessage(row).toString()
        assertFalse(shown, sender in shown || fixture in shown)
        assertTrue(shown, "ordinary content" in shown)
        assertEquals("Password reset instructions", GmailPrivacyMask.mask("Password reset instructions"))
    }

    @Test fun spacedCodesTrailingCodesAndSubjectsAreHidden() {
        assertFalse(GmailPrivacyMask.mask("code: 123 456").contains("456"))
        assertFalse(GmailPrivacyMask.mask("482913 is your verification code").contains("482913"))
        assertFalse(GmailPrivacyMask.mask("رمز 123-456").contains("123"))
        assertEquals("Order 1234 shipping soon", GmailPrivacyMask.mask("Order 1234 shipping soon"))
        val row = org.json.JSONObject().put("subject", "Your code is 654321").put("id", "abcdef12")
        val shown = GmailReadSummary.compactMessage(row).getString("subject")
        assertFalse(shown.contains("654321"))
    }

    @Test fun sendAndReplyAcceptValidCcBccAndRejectBadLists() {
        fun send(extra: String) = GmailWriteIntent.map(org.ecangi.agent.iaaa.NativeToolCall("c", GmailWriteIntent.SEND,
            """{"recipient_email":"a@example.test","subject":"s","body":"b"$extra}"""))
        assertTrue(send(""","cc":["b@example.test"],"bcc":["c@example.test"]""") != null)
        assertTrue(send(""","extra_recipients":["d@example.test"]""") != null)
        assertEquals(null, send(""","cc":["not-an-address"]"""))
        assertEquals(null, send(""","cc":[]"""))
        assertEquals(null, send(""","cc":"b@example.test""""))
        assertEquals(null, send(""","reply_to":"b@example.test""""))
        val reply = GmailWriteIntent.map(org.ecangi.agent.iaaa.NativeToolCall("r", GmailWriteIntent.REPLY,
            """{"thread_id":"abc12345","recipient_email":"a@example.test","message_body":"b","cc":["b@example.test"]}"""))
        assertTrue(reply != null)
    }

    @Test fun listMarksAttachmentsAndOpenedMailShowsWhoReceivedIt() {
        val list = JSONObject("""{"data":{"messages":[{"messageId":"id-abcdef","sender":"Ann <a@example.test>",
            "subject":"Plans","messageTimestamp":"2026-12-11T10:30:00Z","attachmentList":[{"filename":"a.pdf"}]},
            {"messageId":"id-ghijkl","sender":"Bob <b@example.test>","subject":"Hi",
            "messageTimestamp":"2026-12-11T11:30:00Z"}]},"result_type":"completed","success":true,"read_only":true,
            "slug":"${GmailReadSummary.SLUG}","toolkit":"gmail"}""")
        val text = GmailReadSummary.localText(list, "show mail", java.time.ZoneId.of("UTC"))
        assertTrue(text.lines().first { it.contains("Plans") }.contains("📎"))
        assertFalse(text.lines().first { it.contains("Hi") }.contains("📎"))
        val opened = GmailReadSummary.compactMessage(JSONObject("""{"id":"abcdef12","subject":"S",
            "to":"Carol <c@example.test>, Dan <d@example.test>","cc":"Eve <e@example.test>"}"""))
        assertEquals(2, opened.getJSONObject("to").getInt("count"))
        assertEquals("Carol", opened.getJSONObject("to").getJSONArray("names").getString(0))
        assertFalse(opened.toString().contains("example.test"))
    }

    @Test fun anIdenticalWriteWithinFifteenMinutesIsFlaggedOnce() {
        GmailDuplicateGuard.clear()
        val now = 1_000_000_000L
        assertEquals("", GmailDuplicateGuard.warning("k", now, false))
        GmailDuplicateGuard.record("k", now)
        assertTrue(GmailDuplicateGuard.warning("k", now + 5 * 60_000L, false).contains("5 minute"))
        assertTrue(GmailDuplicateGuard.warning("k", now + 60_000L, true).contains("قبل 1 دقيقة"))
        assertEquals("", GmailDuplicateGuard.warning("k", now + 16 * 60_000L, false))
        assertEquals("", GmailDuplicateGuard.warning("other", now + 60_000L, false))
        GmailDuplicateGuard.clear()
    }
}
