package org.ecangi.agent.cleanv2

import org.ecangi.agent.iaaa.photos.PhotoMoveReceipt
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** T5 benchmark: an answer never shows an action as done unless the tool's own output proves it. */
class ActionHonestyTest {
    private fun rec(tool: String, ok: Boolean, out: String) = ToolExecutionRecord("1", tool, ok, out)
    private val savedOk = rec("save_to_file", true, """{"saved":true,"name":"a.txt","bytes":9,"readBack":true}""")
    private val savedNoProof = rec("save_to_file", true, """{"name":"a.txt"}""")
    private val savedFailed = rec("save_to_file", false, "TOOL_FAILED: disk")
    private val reminder = rec("remind_at", true, """{"id":"r1","at":"9:00"}""")
    private val opened = rec("open_app", true, """{"opened":"WhatsApp"}""")
    private val search = rec("web_search", false, "NO_NETWORK")

    @Test fun claimsAreRecognisedInFiveRegisters() {
        listOf("تمّ حفظ الملف", "خلص، بعتلك ياه", "5alas 7fazt el file", "Done, the file is saved.",
            "C'est fait, fichier enregistré.")
            .forEach { assertTrue(it, ActionHonesty.claimsDone(it)) }
        listOf("تمام، شو بدك؟", "Here is the summary.", "Voici le résumé.", "لم أتمكن من ذلك").forEach {
            assertFalse(it, ActionHonesty.claimsDone(it)) }
    }

    @Test fun provenActionsAddNothing() {
        assertNull(ActionHonesty.footer(listOf(savedOk), "تمّ الحفظ", "ar"))
    }

    @Test fun aBlockedOversizedApprovalShowsAnActionableReasonInTheOwnersLanguage() {
        val record = rec("save_to_file", false, "APPROVAL_PREVIEW_TOO_LARGE")
        val ar = ActionHonesty.footer(listOf(record), "تمّ الحفظ", "ar")!!
        val en = ActionHonesty.footer(listOf(record), "Saved", "en")!!
        assertTrue(ar.contains("اطلب محتوى أقصر"))
        assertTrue(en.contains("Action not executed"))
        assertFalse(ar.contains("APPROVAL_PREVIEW_TOO_LARGE"))
    }

    @Test fun aLegacyReminderIdDoesNotProveTheScheduleOrItsDelivery() {
        val check = ActionHonesty.check(listOf(savedOk, reminder), "Saved and scheduled.", "en", asked = true)!!
        assertTrue(check.outcomeUnconfirmed)
        assertTrue(check.text.contains("remind_at"))
        assertTrue(check.text.contains("Check the schedule before retrying"))
        assertFalse(check.text.contains("Check the destination"))
    }

    @Test fun verifiedDocumentsBackSaveClaimsButDoNotBackSharingClaims() {
        val verified = rec("create_document", true, org.ecangi.agent.iaaa.documents.DocumentProof.receipt(
            org.ecangi.agent.iaaa.documents.DocumentFiles.Receipt("created/test.docx", 100,
                listOf("Office ZIP opened", "Office: 4 XML parts independently verified"),
                true, true, "a".repeat(64))).toString())
        val unverified = rec("create_document", true, """{"saved":true,"verified":false}""")
        assertNull(ActionHonesty.footer(listOf(verified), "Saved the document.", "en"))
        assertTrue(ActionHonesty.footer(listOf(verified), "Saved and sent the document.", "en")!!
            .contains("sent, but no such action succeeded"))
        assertTrue(ActionHonesty.footer(listOf(unverified), "Saved the document.", "en")!!
            .contains("create_document» did not succeed"))
    }

    @Test fun readingToolsAreNotActions() {
        assertNull(ActionHonesty.footer(listOf(search), "Done.", "en"))
    }

    @Test fun aFailedActionIsAlwaysShownEvenIfTheAnswerClaimsSuccess() {
        val f = ActionHonesty.footer(listOf(savedFailed), "تمّ حفظ الملف", "ar")!!
        assertTrue(f.contains("✗ لم يتمّ «save_to_file»"))
        assertTrue(ActionHonesty.footer(listOf(savedFailed), "Here you go", "en")!!.contains("did not succeed"))
    }

    @Test fun anUnprovenActionIsFlaggedOnlyWhenTheAnswerClaimsIt() {
        // save needs {"saved":true}
        assertTrue(ActionHonesty.footer(listOf(savedNoProof), "Saved!", "en")!!.contains("✗"))
        assertTrue(ActionHonesty.footer(listOf(opened), "C'est fait", "fr")!!.contains("sans preuve"))
        assertNull(ActionHonesty.footer(listOf(opened), "J'ouvre WhatsApp pour vous.", "fr"))
    }

    @Test fun oneLinePerToolAndOutcome() {
        val f = ActionHonesty.footer(listOf(savedFailed, savedFailed, savedFailed), "x", "en")!!
        assertEquals(2, f.lines().size)
    }

    @Test fun theStatusIsAddedToPlainAndCitedAnswers() {
        val plain = ChatTurn.Reply(org.ecangi.agent.cleanv2.components.ChatMessage("assistant", "تمّ"), null, null)
        val out = ActionHonesty.attach(plain, listOf(savedFailed), "احفظ الملف")
        assertEquals("⚠️ فشل التنفيذ.", out.message.content.lineSequence().first())
        assertFalse(out.message.content.contains("تمّ"))
        val cited = CitedAnswerVerifier.Result(CitedAnswerVerifier.Mode.CHAT,
            listOf(CitedAnswerVerifier.Segment("Saved.", CitedAnswerVerifier.Status.PLAIN, emptyList(), null)),
            emptyMap(), emptyMap())
        val withCited = ActionHonesty.attach(ChatTurn.Reply(
            org.ecangi.agent.cleanv2.components.ChatMessage("assistant", "Saved."), null, cited),
            listOf(savedFailed), "save it")
        assertEquals(1, withCited.cited!!.segments.size)
        assertEquals("⚠️ Execution failed.", withCited.cited!!.segments.first().text.lineSequence().first())
        assertFalse(withCited.message.content.contains("Saved."))
        assertTrue(withCited.message.verification != null)
        assertTrue(ActionHonesty.attach(plain, listOf(savedOk), "q") === plain)
    }

    /** GPT audit T5-001: "done" with no action at all, when he asked for one. */
    @Test fun aClaimWithoutAnyActionIsCaught() {
        val c = ActionHonesty.check(emptyList(), "تمّ إرسال الرسالة لأحمد", "ar", asked = true)!!
        assertTrue(c.contradicts); assertTrue(c.text.contains("لم يُنفَّذ أي إجراء"))
        assertNull(ActionHonesty.check(emptyList(), "Done — here is the summary you asked for.", "en", asked = false))
        assertNull(ActionHonesty.check(listOf(search), "I searched; nothing found.", "en", asked = true))
    }

    /** GPT audit T5-006: a negated claim is not a claim. */
    @Test fun negatedClaimsAreNotClaims() {
        listOf("لم يتمّ الحفظ", "The file wasn't saved.", "Le fichier n'a pas été enregistré.", "ma 3melt shi",
            "مش عملت شي")
            .forEach { assertFalse(it, ActionHonesty.claimsDone(it)) }
        assertTrue(ActionHonesty.claimsDone("لم أجد خطأ، وتمّ الحفظ"))
    }

    /** GPT audit T5-005: a partial action is always shown. */
    @Test fun aPartialActionIsShown() {
        val receipt = PhotoMoveReceipt.Batch(100, 1, 0, 99).json("Trip")
        val f = ActionHonesty.footer(listOf(rec("photos_move", true, receipt)), "Here you go", "en")!!
        assertTrue(f.contains("only partly done")); assertTrue(f.contains("1 of 100"))
    }

    @Test fun legacyPhotoMoveCounterDoesNotClaimVerifiedOrPartlyDone() {
        val old = rec("photos_move", true, """{"moved":1,"requested":100}""")
        val notice = ActionHonesty.footer(listOf(old), "I moved the photos.", "en")!!
        assertFalse(notice.contains("only partly done"))
        assertTrue(notice.contains("no per-item destination readback"))
        assertFalse(notice.contains("no such action succeeded"))
        assertTrue(notice.contains("outcome unconfirmed"))
    }

    /** Re-audit R-T5-01: "saved and sent" with only a save — the send claim is caught. */
    @Test fun eachClaimedKindNeedsItsOwnAction() {
        val c = ActionHonesty.check(listOf(savedOk), "حفظت التقرير وأرسلته لأحمد", "ar", asked = true)!!
        assertTrue(c.contradicts); assertTrue(c.text.contains("«إرسال»")); assertFalse(c.text.contains("«حفظ»"))
        assertNull(ActionHonesty.check(listOf(savedOk), "حفظت التقرير", "ar", asked = true))
        val sent = rec("compose_message", true, """{"opened":"whatsapp"}""")
        assertFalse(ActionHonesty.check(listOf(savedOk, sent), "Saved it and sent it.", "en",
            asked = true)!!.text.contains("no such action"))
        assertEquals(setOf(ActionHonesty.Kind.SEND), ActionHonesty.claimedKinds("ba3atetlo ya"))
        assertTrue(ActionHonesty.claimedKinds("ما بعتتلو شي").isEmpty())
        assertTrue(ActionHonesty.claimedKinds("Here is a sentence about it.").isEmpty())
    }

    /** PR #8 A-02: an opened message window is not proof of sending — said as "not proven", not as "did not happen". */
    @Test fun anOpenedMessageIsNotProofOfSending() {
        val composed = rec("compose_message", true, """{"opened":"whatsapp"}""")
        val c = ActionHonesty.check(listOf(composed), "بعتتلو الرسالة", "ar", asked = true)!!
        assertTrue(c.text.contains("لا دليل على أن «إرسال» حصل")); assertFalse(c.text.contains("لم تنجح أي عملية"))
        val none = ActionHonesty.check(listOf(savedOk), "Sent!", "en", asked = true)!!
        assertTrue(none.text.contains("no such action succeeded"))
    }
    @Test fun connectorFailureIsAnArabicActionableNoticeNotAGeneralAnswer() {
        val cited = CitedAnswerVerifier.Result(CitedAnswerVerifier.Mode.CHAT, emptyList(), emptyMap(), emptyMap(),
            answer = "لم أتمكن من الربط.")
        val reply = ChatTurn.Reply(org.ecangi.agent.cleanv2.components.ChatMessage("assistant", cited.answer,
            verification = org.ecangi.agent.iaaa.cite.VerificationCodec.encode(cited)), null, cited)
        val failed = rec("composio_connect", false,
            """{"success":false,"toolkit":"gmail","error":{"code":"AUTH","provider_message":"secret marker"}}""")
        val rendered = ActionHonesty.attach(reply, listOf(failed), "اربط Gmail")
        assertTrue(rendered.message.content.contains("راجِع مفتاح Composio"))
        assertTrue(rendered.message.content.contains("gmail"))
        assertFalse(rendered.message.content.contains("secret marker"))
        assertNull(rendered.message.verification)
        assertNull(rendered.cited)
    }
    @Test fun activeGmailWithoutSearchHitsReplacesTheModelsRelinkAdvice() {
        val content = "الربط لسّا ما اكتمل. اضغط ربط Gmail من جديد."
        val cited = CitedAnswerVerifier.Result(CitedAnswerVerifier.Mode.CHAT, emptyList(), emptyMap(), emptyMap(),
            answer = content)
        val reply = ChatTurn.Reply(org.ecangi.agent.cleanv2.components.ChatMessage("assistant", content,
            verification = org.ecangi.agent.iaaa.cite.VerificationCodec.encode(cited)), null, cited)
        val result = rec("composio_search", true, """{"success":true,"toolkit":"gmail","connection_status":"connected","tools":[]}""")
        val rendered = ActionHonesty.attach(reply, listOf(result), "ابحث في Gmail")
        assertEquals("Gmail مرتبط، لكن بحث كومبوزيو لم يجد أداة مناسبة لهذا الطلب.", rendered.message.content)
        assertNull(rendered.message.verification)
        assertNull(rendered.cited)
    }

    @Test fun successfulReadShowsOnlyNativeGmailDataAndItsSource() {
        val unsafe = "الربط لسا ما مكتمل. اضغط ربط Gmail."
        val reply = ChatTurn.Reply(org.ecangi.agent.cleanv2.components.ChatMessage("assistant", unsafe), null, null)
        val result = rec("composio_execute", true,
            """{"success":true,"toolkit":"gmail","slug":"GMAIL_FETCH_EMAILS","result_type":"completed","read_only":true,"data":{"messages":[{"subject":"synthetic fixture"}]}}""")
        val rendered = ActionHonesty.attach(reply, listOf(result), "اقرأ بريدي من Gmail")
        assertEquals("من Gmail", rendered.message.content.lineSequence().first())
        assertTrue(rendered.message.content.contains("synthetic fixture"))
        assertFalse(rendered.message.content.contains(unsafe))
        assertNull(rendered.message.unverifiedLabel)
    }

    @Test fun findingAToolIsNotAnAchievementThatKeepsTheModelsClaim() {
        val claim = "تم إنجاز المهمة."
        val reply = ChatTurn.Reply(org.ecangi.agent.cleanv2.components.ChatMessage("assistant", claim), null, null)
        val status = rec("composio_search", true,
            """{"success":true,"toolkit":"gmail","connection_status":"connected","tools":[]}""")
        val found = listOf("tool_find", "tool_details").map { rec(it, true, """{"success":true}""") }
        assertFalse(ActionHonesty.attach(reply, found + status, "ابحث في Gmail").message.content.contains(claim))
    }

    @Test fun activeGmailWithSearchHitsCannotBecomeAdviceToRelink() {
        val content = "الربط لسا ما مكتمل. اضغط ربط Gmail."
        val reply = ChatTurn.Reply(org.ecangi.agent.cleanv2.components.ChatMessage("assistant", content), null, null)
        val result = rec("composio_search", true,
            """{"success":true,"toolkit":"gmail","connection_status":"connected","tools":[{"tool_slug":"GMAIL_FETCH_EMAILS","toolkit":"gmail","connection_status":"connected"}]}""")
        val rendered = ActionHonesty.attach(reply, listOf(result), "اقرأ بريدي من Gmail")
        assertTrue(rendered.message.content.contains("Gmail مرتبط"))
        assertFalse(rendered.message.content.contains("الربط لسا ما مكتمل"))
        assertFalse(rendered.message.content.contains("اضغط ربط"))
        assertNull(rendered.message.unverifiedLabel)
    }

    @Test fun nativeReadNeverRetainsTheGeneralAnswerPresentationAfterCoreRendering() {
        val heading = "من Gmail"
        val display = heading + "\nلا رسائل مطابقة."
        val cited = CitedAnswerVerifier.Result(CitedAnswerVerifier.Mode.CHAT,
            listOf(CitedAnswerVerifier.Segment(heading, CitedAnswerVerifier.Status.PLAIN, emptyList(), null)),
            emptyMap(), emptyMap(), answer = heading)
        val message = org.ecangi.agent.cleanv2.components.ChatMessage("assistant", heading,
            verification = org.ecangi.agent.iaaa.cite.VerificationCodec.encode(cited))
        val result = rec("composio_execute", true,
            """{"success":true,"toolkit":"gmail","slug":"GMAIL_FETCH_EMAILS","result_type":"completed","read_only":true,"data":{"messages":[]}}""")
            .copy(actionReportRendered = true)
        val rendered = ActionHonesty.attach(ChatTurn.Reply(message, null, cited), listOf(result), "اقرأ بريدي من Gmail")
        assertEquals(display, rendered.message.content)
        assertNull(rendered.message.verification)
        assertNull(rendered.cited)
    }

    @Test fun realChatReplyKeepsSubjectPunctuationWithoutShowingRawReceipt() {
        val data = """{"messages":[{"subject":"Reference [17]   note:deadbeef"}]}"""
        val receipt = rec("composio_execute", true,
            """{"success":true,"toolkit":"gmail","slug":"GMAIL_FETCH_EMAILS","result_type":"completed","read_only":true,"data":$data}""")
        val unsafe = org.ecangi.agent.iaaa.AgentAnswer(
            """{"mode":"chat","answer":"Reconnect first","citations":[],"claimed_actions":["composio_execute"]}""", listOf(receipt), 1)
        val native = org.ecangi.agent.iaaa.ExecutionOutcomeGuard.apply(
            unsafe, listOf(receipt), listOf(receipt), "اقرأ بريدي", true)
        val reply = ChatTurn.reply(native, org.ecangi.agent.iaaa.AnswerSourceFlow(), { error(it) }, "اقرأ بريدي")
        assertTrue(reply.message.content.startsWith("من Gmail\n"))
        assertTrue(reply.message.content.contains("Reference [17] note:deadbeef"))
        assertFalse(reply.message.content.contains("{"))
        assertTrue(reply.message.localConnectorResult)
        assertNull(reply.cited)
    }
}
