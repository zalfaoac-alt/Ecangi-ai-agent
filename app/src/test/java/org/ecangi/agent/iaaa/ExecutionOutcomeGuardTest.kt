package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Build 770 owner incident: actual execution receipts must govern the visible answer. */
class ExecutionOutcomeGuardTest {
    private val question = "اكتب ملف PDF باسم Report.pdf"
    private val successClaim = "أُنشئ الملف بنجاح وجرى التحقق من قراءته."
    private fun envelope(answer: String) = JSONObject().put("mode", "chat")
        .put("answer", answer).put("citations", JSONArray())
        .put("claimed_actions", JSONArray().put("save_to_file")).toString()

    private class Script(private val calls: List<NativeToolCall>, private val answer: String) : LLMProvider {
        private var rounds = 0
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
            if (rounds++ == 0 && calls.isNotEmpty()) ModelTurn(null, calls) else ModelTurn(answer)
    }

    private fun call(id: String = "file1", name: String = "Report.pdf") =
        NativeToolCall(id, "save_to_file", JSONObject().put("filename", name).put("content", "test").toString())

    private suspend fun run(calls: List<NativeToolCall>, answer: String = successClaim,
                            output: (JSONObject) -> String): AgentAnswer {
        val tool = object : NativeTool {
            override val definition = ToolDefinition("save_to_file", "Save a PDF", JSONObject())
            override suspend fun execute(arguments: JSONObject): String = output(arguments)
        }
        val approval = object : ToolAuthorization {
            override suspend fun approved(call: NativeToolCall, arguments: JSONObject) = true
        }
        return NativeToolOrchestrator(Script(calls, envelope(answer)), listOf(tool),
            mapOf("save_to_file" to ToolPermission.APPROVAL_REQUIRED), approval, allowModules = false)
            .run(question, envelopeMode = true)
    }

    private fun visible(answer: AgentAnswer): String = JSONObject(answer.text).getString("answer")

    @Test fun exceptionMustNotBecomeSuccessfulCreationOrVerification() = runBlocking {
        val result = run(listOf(call())) { throw IllegalArgumentException("fixture failure") }
        assertEquals("TOOL_FAILED:IllegalArgumentException", result.toolResults.single().output)
        assertFalse(result.toolResults.single().success)
        val display = visible(result)
        assertFalse("The model's false claim reached the answer", display.contains(successClaim))
        assertEquals("⚠️ فشل التنفيذ.", display.lineSequence().first())
    }

    @Test fun structuredFailureCannotBecomeSuccessfulCreation() = runBlocking {
        val result = run(listOf(call())) { """{"saved":false,"error":"write failed"}""" }
        assertFalse(result.toolResults.single().success)
        val display = visible(result)
        assertFalse(display.contains(successClaim))
        assertEquals("⚠️ فشل التنفيذ.", display.lineSequence().first())
    }

    @Test fun noToolCallCannotBecomeCompletedFileCreation() = runBlocking {
        val result = run(emptyList()) { error("No tool should run in this fixture") }
        assertTrue(result.toolResults.isEmpty())
        val display = visible(result)
        // Owner's rule (Dec 10 2026): a claim of something that never ran is not shown at all.
        assertEquals("⚠️ لم يُنفَّذ شيء مما طُلب.", display.lineSequence().first())
        assertFalse(display.contains(successClaim))
    }

    @Test fun savedFileWithoutReadBackCannotBeCalledVerified() = runBlocking {
        val result = run(listOf(call())) { """{"saved":true,"filename":"Report.pdf","bytes":123,"readBack":false}""" }
        val display = visible(result)
        assertFalse(display.contains(successClaim))
        assertEquals("⚠️ لم يكتمل التنفيذ.", display.lineSequence().first())
        assertEquals("حفظ ملف: حُفظ «Report.pdf» لكن لم أتمكن من إعادة فتحه.", display.lineSequence().drop(1).first())
    }

    @Test fun oneFailedWriteCannotBecomeAllFilesCompleted() = runBlocking {
        val claim = "أُنشئت جميع الملفات بنجاح وجرى التحقق منها."
        val result = run(listOf(call(), call("file2", "Second.pdf")), claim) { args ->
            if (args.getString("filename") == "Second.pdf") throw IllegalArgumentException("fixture")
            """{"saved":true,"filename":"Report.pdf","bytes":123,"readBack":true}"""
        }
        assertEquals(listOf(true, false), result.toolResults.map { it.success })
        val display = visible(result)
        assertFalse(display.contains(claim))
        assertEquals("⚠️ لم يكتمل التنفيذ.", display.lineSequence().first())
        assertEquals("حفظ ملف: حُفظ «Report.pdf» وأُعيد فتحه؛ لم أطابق محتواه.", display.lineSequence().drop(1).first())
        assertEquals("حفظ ملف: فشل ولم يُنفَّذ.", display.lineSequence().drop(2).first())
    }

    @Test fun genuineSavedAndReadBackReceiptAllowsTruthfulConfirmation() = runBlocking {
        val result = run(listOf(call())) { """{"saved":true,"filename":"Report.pdf","bytes":123,"readBack":true}""" }
        assertTrue(result.toolResults.single().success)
        val display = visible(result)
        assertEquals("حفظ ملف: حُفظ «Report.pdf» وأُعيد فتحه؛ لم أطابق محتواه.", display.lineSequence().first())
        assertTrue(display.endsWith(successClaim))
    }

    @Test fun oneNativeStatusSurvivesActualChatRenderingWithoutDuplicateWarning() = runBlocking {
        val result = run(listOf(call())) { throw IllegalArgumentException("fixture failure") }
        val display = visible(result)
        val reply = org.ecangi.agent.cleanv2.ChatTurn.reply(result, AnswerSourceFlow(), { it }, question)
        assertEquals(display, reply.message.content)
        assertEquals(1, reply.message.content.lineSequence().count { it == "⚠️ فشل التنفيذ." })
        assertFalse(reply.message.content.contains(successClaim))
    }

    @Test fun actualFailureStatusIsExactInEnglishAndFrenchRegardlessOfProse() {
        val record = ToolExecutionRecord("f", "save_to_file", false, "TOOL_FAILED:IllegalArgumentException")
        val original = AgentAnswer("Unrelated model prose", listOf(record), 1)
        val en = ExecutionOutcomeGuard.apply(original, listOf(record), listOf(record), "Write the file", true)
        val fr = ExecutionOutcomeGuard.apply(original, listOf(record), listOf(record), "Écris le fichier", true)
        assertEquals("⚠️ Execution failed.", visible(en).lineSequence().first())
        assertEquals("⚠️ L’exécution a échoué.", visible(fr).lineSequence().first())
    }

    @Test fun reminderAnswerUsesThePersistedTimeInsteadOfModelTime() {
        val receipt = JSONObject().put("receipt", "schedule-local-state-v1").put("operation", "remind_at")
            .put("id", "fixture-reminder").put("enabled", true).put("daily", false)
            .put("time", "2026-12-10T17:04").put("days", "")
            .put("instruction_hash", FileWriteProof.digest("Test reminder".toByteArray(Charsets.UTF_8)))
            .put("delivery_verified", false).put("requested_in_minutes", 5)
            .put("device_time", "2026-12-10T16:59+02:00[Asia/Beirut]")
        val record = ToolExecutionRecord("reminder", "remind_at", true, receipt.toString())
        val raw = JSONObject(envelope("سجّلت التذكير الساعة 17:16."))
            .put("claimed_actions", JSONArray().put("remind_at")).toString()
        val original = AgentAnswer(raw, listOf(record), 2)
        val result = ExecutionOutcomeGuard.apply(original, listOf(record), listOf(record), "ذكرني بعد 5 دقائق", true)
        val display = visible(result)
        assertEquals("⏰ سجّلت التذكير الساعة 17:04 (2026-12-10).", display)
        assertFalse(display.contains("17:16"))
    }

    /** Owner's test, Dec 11 2026: a reminder for today shows the minute only, without the date. */
    @Test fun aReminderForTodayShowsOnlyTheMinute() {
        val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Beirut")).toString()
        val receipt = JSONObject().put("receipt", "schedule-local-state-v1").put("operation", "remind_at")
            .put("id", "fixture-today").put("enabled", true).put("daily", false)
            .put("time", "${today}T23:58").put("days", "")
            .put("instruction_hash", FileWriteProof.digest("Water".toByteArray(Charsets.UTF_8)))
            .put("delivery_verified", false).put("requested_in_minutes", 2)
            .put("device_time", "${today}T23:56+02:00[Asia/Beirut]")
        val record = ToolExecutionRecord("reminder", "remind_at", true, receipt.toString())
        val raw = JSONObject(envelope("تم.")).put("claimed_actions", JSONArray().put("remind_at")).toString()
        val result = ExecutionOutcomeGuard.apply(AgentAnswer(raw, listOf(record), 2), listOf(record), listOf(record),
            "ذكرني", true)
        assertEquals("⏰ سجّلت التذكير الساعة 23:58.", visible(result))
    }

    /** P1 reopening: flags alone do not prove a document was created or reopened. */
    @Test fun documentWithoutUsableProofShowsOneUnconfirmedStatusAboveOriginalAnswerAndMatchesWorkspace() =
        runBlocking {
        val claim = "أُنشئ مستند Word باسم ملاحظات.docx وتحقّقتُ من صحته وحُفظ."
        val prompt = "أنشئ مستند Word باسم ملاحظات"
        val args = JSONObject("""{"format":"docx","title":"ملاحظات","content":{"blocks":[{"type":"paragraph","text":"Test"}]}}""")
        val tool = object : NativeTool {
            override val definition = ToolDefinition("create_document", "Create a document", JSONObject())
            override suspend fun execute(arguments: JSONObject): String = """{"saved":true,"verified":true}"""
        }
        val approval = object : ToolAuthorization {
            override suspend fun approved(call: NativeToolCall, arguments: JSONObject) = true
        }
        val journal = org.ecangi.agent.iaaa.live.LiveExecutionJournal("p1-doc-fixture")
        val result = kotlinx.coroutines.withContext(journal) {
            NativeToolOrchestrator(Script(listOf(NativeToolCall("doc1", "create_document", args.toString())),
                JSONObject(envelope(claim)).put("claimed_actions", JSONArray().put("create_document")).toString()),
                listOf(tool), mapOf("create_document" to ToolPermission.APPROVAL_REQUIRED), approval,
                allowModules = false)
                .run(prompt, envelopeMode = true)
        }
        val event = journal.events.value.single()
        assertEquals(org.ecangi.agent.iaaa.live.LivePhase.UNVERIFIED, event.phase)
        assertEquals(org.ecangi.agent.iaaa.live.LiveReason.RECEIPT_MISSING, event.reason)
        val display = org.ecangi.agent.cleanv2.ChatTurn.reply(result, AnswerSourceFlow(), { it },
            prompt).message.content
        // The unconfirmed claim («تحقّقتُ من صحته») is replaced by one plain line.
        assertEquals("إنشاء مستند: لم أتأكد من النتيجة؛ تحقّق قبل إعادة المحاولة.", display)
        assertFalse(display.contains(claim))
        assertEquals(org.ecangi.agent.iaaa.execution.StepVerifier.Status.UNCONFIRMED,
            ExecutionOutcomeGuard.assess(result.toolResults).single().status)
    }

    @Test fun executedWithoutIndependentProofKeepsModelProseOnlyBelowExplicitStatus() {
        val claim = "جهّزت لك الرسالة."
        val rec = ToolExecutionRecord("msg", "compose_message", true, """{"opened":"WhatsApp"}""")
        val raw = JSONObject(envelope(claim)).put("claimed_actions", JSONArray().put("compose_message")).toString()
        val result = ExecutionOutcomeGuard.apply(AgentAnswer(raw, listOf(rec), 2),
            listOf(rec), listOf(rec), "جهّز رسالة واتساب", true)
        val display = visible(result)
        // Owner's rule: an action that ran with nothing for him to check adds no status block.
        assertEquals(claim, display)
    }

    @Test fun missingDocumentKeepsTheOriginalAnswerOnlyBelowTheNoExecutionStatus() = runBlocking {
        val result = run(emptyList()) { error("No action may be dispatched") }
        assertTrue(result.toolResults.isEmpty())
        val display = visible(result)
        assertEquals("⚠️ لم يُنفَّذ شيء مما طُلب.", display.lineSequence().first())
        assertFalse(display.contains(successClaim))
    }

    @Test fun nativeActionStatusUsesOwnerLanguageDisplayNamesRatherThanToolIds() {
        val cases = listOf(
            Triple("save_to_file", "احفظ ملفاً", "حفظ ملف"),
            Triple("create_document", "أنشئ مستنداً", "إنشاء مستند"),
            Triple("save_to_file", "Save the file", "Save file"),
            Triple("create_document", "Create the document", "Create document"),
            Triple("save_to_file", "Enregistre le fichier", "Enregistrer un fichier"),
            Triple("create_document", "Crée le document", "Créer un document")
        )
        for ((tool, prompt, label) in cases) {
            val record = ToolExecutionRecord("fixture", tool, false, "TOOL_FAILED:IllegalArgumentException")
            val original = AgentAnswer(envelope("Untrusted prose"), listOf(record), 1)
            val display = visible(ExecutionOutcomeGuard.apply(original, listOf(record), listOf(record), prompt, true))
            assertEquals(prompt, label, display.lineSequence().drop(1).first().substringBefore(':'))
            assertFalse(display.contains(tool))
        }
    }

    @Test fun structuredDocumentClaimWithoutDispatchIsReportedWithoutKeywordInference() = runBlocking {
        val prompt = "ملاحظاتي اليوم"
        val claim = "أُنشئ مستند Word باسم ملاحظات.docx."
        val raw = JSONObject(envelope(claim)).put("claimed_actions", JSONArray().put("create_document")).toString()
        val result = NativeToolOrchestrator(Script(emptyList(), raw), emptyList(), emptyMap(),
            allowModules = false).run(prompt, envelopeMode = true)
        assertTrue(result.toolResults.isEmpty())
        val display = visible(result)
        assertEquals("⚠️ لم يُنفَّذ شيء مما طُلب.", display.lineSequence().first())
        assertEquals("إنشاء مستند: لم يُنفَّذ.", display.lineSequence().drop(1).first())
        assertFalse(display.contains(claim))
    }

    @Test fun structuredEmptyClaimsDoNotInventAMissingActionFromOwnerWords() {
        val prose = "هذه طريقة إنشاء المستند."
        val raw = JSONObject(envelope(prose)).put("claimed_actions", JSONArray()).toString()
        val result = ExecutionOutcomeGuard.apply(AgentAnswer(raw, emptyList(), 1),
            emptyList(), emptyList(), question, true)
        assertEquals(prose, visible(result))
    }

    @Test fun malformedClaimFieldCannotHideUnconfirmedExecution() {
        val claim = "جهّزت لك الرسالة."
        val raw = JSONObject(envelope(claim)).put("claimed_actions", "compose_message").toString()
        val record = ToolExecutionRecord("msg", "compose_message", true, """{"opened":"WhatsApp"}""")
        val result = ExecutionOutcomeGuard.apply(AgentAnswer(raw, listOf(record), 1),
            listOf(record), listOf(record), "جهّز رسالة واتساب", true)
        val display = visible(result)
        assertEquals(claim, display)   // it ran; a malformed claim field adds no false failure
    }

    /** P11: a successful Android request is not evidence that WhatsApp appeared or sent anything. */
    @Test fun phoneLaunchRequestWithoutForegroundProofHasAnExplicitUnconfirmedStatus() {
        val claim = "فتحت واتساب وأرسلت الرسالة."
        val raw = JSONObject(envelope(claim)).put("claimed_actions", JSONArray().put("compose_message")).toString()
        val receipt = JSONObject().put("receipt", "phone-activity-handoff-v1")
            .put("target", "WhatsApp message").put("launch_requested", true)
            .put("foreground_confirmed", false).put("effect_verified", false)
        val record = ReturnedToolResult.record("msg", "compose_message", receipt.toString())
        val result = ExecutionOutcomeGuard.apply(AgentAnswer(raw, listOf(record), 2),
            listOf(record), listOf(record), "جهّز رسالة واتساب", true)
        val display = visible(result)
        assertEquals("تجهيز رسالة: طلبت فتح التطبيق لكنه لم يظهر على الشاشة؛ لم يُرسل شيء.", display)
        assertFalse(display.contains(claim))   // «أرسلت الرسالة» never reaches the owner
        assertEquals(org.ecangi.agent.iaaa.execution.StepVerifier.Status.UNCONFIRMED,
            ExecutionOutcomeGuard.assess(listOf(record)).single().status)
    }

    @Test fun observingThePhoneAppDoesNotProveTheExternalAction() {
        val receipt = JSONObject().put("receipt", "phone-activity-handoff-v1")
            .put("target", "WhatsApp message").put("launch_requested", true)
            .put("foreground_confirmed", true).put("effect_verified", false)
        val record = ReturnedToolResult.record("msg", "compose_message", receipt.toString())
        val raw = JSONObject(envelope("تم إرسال الرسالة.")).put("claimed_actions",
            JSONArray().put("compose_message")).toString()
        val result = ExecutionOutcomeGuard.apply(AgentAnswer(raw, listOf(record), 2),
            listOf(record), listOf(record), "جهّز رسالة واتساب", true)
        val display = visible(result)
        assertEquals("تجهيز رسالة: ظهر التطبيق والرسالة جاهزة؛ الإرسال عليك، ولم يرسل إيجل شيئاً.", display)
        assertEquals(org.ecangi.agent.iaaa.execution.StepVerifier.Status.EXECUTED,
            ExecutionOutcomeGuard.assess(listOf(record)).single().status)
        assertFalse(display.contains("تم إرسال الرسالة."))
    }

    @Test fun openAppRequiresWindowEvidenceInsteadOfGenericExecution() {
        val raw = JSONObject(envelope("فتحت التطبيق.")).put("claimed_actions", JSONArray().put("open_app")).toString()
        val receipt = JSONObject().put("receipt", "phone-activity-handoff-v1")
            .put("target", "app").put("launch_requested", true)
            .put("foreground_confirmed", false).put("effect_verified", false)
        val record = ReturnedToolResult.record("app", "open_app", receipt.toString())
        assertEquals(org.ecangi.agent.iaaa.execution.StepVerifier.Status.UNCONFIRMED,
            ExecutionOutcomeGuard.assess(listOf(record)).single().status)
        val result = ExecutionOutcomeGuard.apply(AgentAnswer(raw, listOf(record), 2),
            listOf(record), listOf(record), "افتح التطبيق", true)
        assertEquals("فتح تطبيق: طلبت فتح التطبيق لكنه لم يظهر على الشاشة.", visible(result))
    }
    @Test fun missingComposioDispatchNamesTheOperationAndTheMissingEvidenceInOneArabicLine() = runBlocking {
        val raw = JSONObject(envelope("أُرسل البريد من Gmail."))
            .put("claimed_actions", JSONArray().put("composio_execute")).toString()
        val result = NativeToolOrchestrator(Script(emptyList(), raw), emptyList(), emptyMap(),
            allowModules = false).run("أرسل البريد", envelopeMode = true)
        assertTrue(result.toolResults.isEmpty())
        assertEquals("⚠️ لم يُنفَّذ إجراء كومبوزيو، إذ لا يوجد له سجلّ تنفيذ في هذه المحاولة.", visible(result))
    }

    @Test fun unrecognizedClaimNeverBecomesASpecificActionOrAnInventedCause() = runBlocking {
        val raw = JSONObject(envelope("رُفضت الموافقة على إرسال البريد."))
            .put("claimed_actions", JSONArray().put("unknown_tool_fixture")).toString()
        val result = NativeToolOrchestrator(Script(emptyList(), raw), emptyList(), emptyMap(),
            allowModules = false).run("أرسل البريد", envelopeMode = true)
        assertTrue(result.toolResults.isEmpty())
        val text = visible(result)
        assertEquals("⚠️ لا أستطيع تسمية الإجراء غير المنفّذ، إذ لا يوجد له سجلّ تنفيذ في هذه المحاولة.", text)
        assertFalse(text.contains("unknown_tool_fixture"))
        assertFalse(text.contains("رُفضت"))
    }

    @Test fun aGmailMessageReadKeepsTheModelSummaryUnderTheSourceLine() {
        val receipt = JSONObject().put("success", true).put("toolkit", "gmail").put("slug",
            "GMAIL_FETCH_MESSAGE_BY_MESSAGE_ID")
            .put("result_type", "completed").put("read_only", true)
            .put("data", JSONObject().put("subject", "Login").put("untrusted_body", "A new login"))
        val record = ToolExecutionRecord("m", "composio_execute", true, receipt.toString(), actionVerdict =
            org.ecangi.agent.iaaa.execution.StepVerifier.Verdict(
            org.ecangi.agent.iaaa.execution.StepVerifier.Status.EXECUTED, "app reported completion"))
        val raw = JSONObject(envelope("تنبيه بتسجيل دخول جديد إلى حسابك.")).put("claimed_actions",
            JSONArray()).toString()
        val result = ExecutionOutcomeGuard.apply(AgentAnswer(raw, listOf(record), 2), listOf(record), listOf(record),
            "اقرأ الرسالة", true)
        assertEquals("من Gmail\n\nتنبيه بتسجيل دخول جديد إلى حسابك.", visible(result))
    }

    @Test fun aComposioRunWithoutDataStillShowsOnlyTheNativeLine() {
        val receipt = JSONObject().put("success", true).put("toolkit", "gmail").put("slug", "GMAIL_SEND_EMAIL")
            .put("result_type", "completed").put("read_only", false)
        val record = ToolExecutionRecord("s", "composio_execute", true, receipt.toString(), actionVerdict =
            org.ecangi.agent.iaaa.execution.StepVerifier.Verdict(
            org.ecangi.agent.iaaa.execution.StepVerifier.Status.EXECUTED, "app reported completion"))
        val raw = JSONObject(envelope("أُرسل.")).put("claimed_actions", JSONArray().put("composio_execute")).toString()
        val result = ExecutionOutcomeGuard.apply(AgentAnswer(raw, listOf(record), 2), listOf(record), listOf(record),
            "أرسل", true)
        assertFalse(visible(result).contains("أُرسل."))
    }

    @Test fun aRefusedCallRedoneByTheSameToolIsNotReportedAsUnfinished() {
        // Owner's phone, Dec 12 2026: "إجراء آخر: فشل" then "إجراء آخر: نُفّذ" for one lesson read as an unfinished
        // job.
        val refused = ToolExecutionRecord("a", "learn_lesson", true, """{"status":"error","reason":"replaces must be the [id] of exactly one listed lesson"}""",
            actionVerdict = org.ecangi.agent.iaaa.execution.StepVerifier.Verdict(
            org.ecangi.agent.iaaa.execution.StepVerifier.Status.FAILED, "refused"))
        val saved = ToolExecutionRecord("b", "learn_lesson", true, """{"status":"saved","id":"x"}""",
            actionVerdict = org.ecangi.agent.iaaa.execution.StepVerifier.Verdict(
            org.ecangi.agent.iaaa.execution.StepVerifier.Status.EXECUTED, "saved"))
        val raw = JSONObject(envelope("حفظت القاعدة الجديدة.")).put("claimed_actions",
            JSONArray().put("learn_lesson")).toString()
        val shown = visible(ExecutionOutcomeGuard.apply(AgentAnswer(raw, listOf(refused, saved), 2),
            listOf(refused, saved), listOf(refused, saved), "صحّح", true))
        assertFalse(shown, shown.contains("فشل"))
        assertFalse(shown, shown.contains("إجراء آخر"))
        // A failure that is not redone is still reported.
        val alone = visible(ExecutionOutcomeGuard.apply(AgentAnswer(raw, listOf(refused), 2), listOf(refused),
            listOf(refused), "صحّح", true))
        assertTrue(alone, alone.contains("حفظ درس"))
    }
}
