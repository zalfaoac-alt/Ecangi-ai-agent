package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.junit.Assert.*
import org.junit.Test

class StepVerifierTest {
    @Test fun failuresRefusalsAndEmptyOutputAreNeverDone() {
        assertFalse(StepVerifier.verify("web_search", false, "boom").ok)
        assertFalse(StepVerifier.verify("web_search", true, "TOOL_FAILED:IOException").ok)
        assertFalse(StepVerifier.verify("set_alarm", true, "").ok)
        assertFalse(StepVerifier.verify("set_alarm", true, """{"ok":false,"code":"PERMISSION_DENIED","reason":"x"}""").ok)
    }

    @Test fun eachToolIsJudgedByItsOwnOutput() {
        assertTrue(StepVerifier.verify("web_search", true, """{"results":[{"url":"https://a.b"}]}""").ok)
        assertFalse(StepVerifier.verify("web_search", true, """{"results":[]}""").ok)
        assertTrue(StepVerifier.verify("read_web_page", true, """{"sourceId":"s1","text":"..."}""").ok)
        assertFalse(StepVerifier.verify("read_web_page", true, """{"error":"blocked"}""").ok)
        assertTrue(StepVerifier.verify("arithmetic", true, """{"result":42}""").ok)
        assertTrue(StepVerifier.verify("save_to_file", true, """{"saved":true,"filename":"phones.md","bytes":40,"readBack":true}""").ok)
        assertFalse(StepVerifier.verify("read_web_page", true, """{"httpCode":403,"sourceId":null,"text":""}""").ok)
        assertFalse(StepVerifier.verify("save_to_file", true, "I wrote it").ok)       // no confirmation from the tool
        assertFalse(StepVerifier.verify("set_alarm", true, """{"error":"no clock app"}""").ok)
    }

    @Test fun theReportMarksWhatWasCheckedAndWhatWasNot() {
        val s = listOf(ExecutionStore.Step("1", "ابحث", "web_search", "{}", "c", ExecutionStore.StepState.DONE, verified = true),
            ExecutionStore.Step("2", "احفظ", "save_to_file", "{}", "c", ExecutionStore.StepState.FAILED, verified = false))
        val t = ExecutionStore.Task("t", "مقارنة", "o", State.VERIFYING, s)
        assertFalse(StepVerifier.allVerified(t))
        val r = StepVerifier.report(t)
        assertTrue(r.contains("✓ 1. ابحث")); assertTrue(r.contains("✗ 2. احفظ"))
        assertTrue(StepVerifier.allVerified(t.copy(steps = s.map { it.copy(state = ExecutionStore.StepState.DONE, verified = true) })))
    }

    /** GPT audit T5-003/004/005 (2026-11-28). */
    @Test fun aNumberSomewhereIsNotAResult() {
        assertFalse(StepVerifier.verify("arithmetic", true, "Error at position 5").ok)
        assertFalse(StepVerifier.verify("arithmetic", true, """{"error":"division by zero","result":0}""").ok)
        assertTrue(StepVerifier.verify("arithmetic", true, """{"result":"12.5"}""").ok)
    }

    @Test fun aSaveCountsOnlyWhenReadBack() {
        assertFalse(StepVerifier.verify("save_to_file", true, """{"saved":true,"filename":"a.txt"}""").ok)
        assertFalse(StepVerifier.verify("save_to_file", true, """{"saved":true,"filename":"a.txt","bytes":9,"readBack":false}""").ok)
        assertFalse(StepVerifier.verify("save_to_file", true, """{"saved":true,"filename":"a.txt","bytes":0,"readBack":true}""").ok)
    }

    @Test fun oneOfAHundredIsPartialNotVerified() {
        val v = StepVerifier.verify("photos_move", true, """{"moved":1,"requested":100,"album":"Trip"}""")
        assertEquals(StepVerifier.Status.PARTIAL, v.status); assertFalse(v.verified); assertTrue(v.reason.contains("1 of 100"))
        assertEquals(StepVerifier.Status.VERIFIED, StepVerifier.verify("photos_move", true, """{"moved":100,"requested":100}""").status)
        assertEquals(StepVerifier.Status.VERIFIED, StepVerifier.verify("photos_copy", true, """{"copied":3}""").status)
    }

    /** Corrective register F10: a document read that reports status "error" is a failure, never executed. */
    @Test fun aDocumentReadThatReportsAnErrorFails() {
        val v = StepVerifier.verify("read_document", true, """{"status":"error","reason":"file not found"}""")
        assertEquals(StepVerifier.Status.FAILED, v.status)
    }

    /** Corrective register F11: copying zero of ten photos is a failure, not an executed step. */
    @Test fun copyingNothingIsAFailure() {
        assertEquals(StepVerifier.Status.FAILED, StepVerifier.verify("photos_copy", true, """{"copied":0,"requested":10,"album":"A"}""").status)
        assertEquals(StepVerifier.Status.FAILED, StepVerifier.verify("photos_move", true, """{"moved":0,"requested":10}""").status)
        assertEquals(StepVerifier.Status.PARTIAL, StepVerifier.verify("photos_copy", true, """{"copied":3,"requested":10}""").status)
        assertEquals(StepVerifier.Status.VERIFIED, StepVerifier.verify("photos_copy", true, """{"copied":10,"requested":10}""").status)
    }

    @Test fun pdfStructureCanNeverProveSavedContent() {
        val structure = """{"saved":true,"filename":"area.pdf","bytes":42,"readBack":true,"verification":"structural","pages":1}"""
        val v = StepVerifier.verify("save_to_file", true, structure)
        assertEquals(StepVerifier.Status.EXECUTED, v.status)
        assertFalse(v.verified)
        val text = """{"saved":true,"filename":"area.txt","bytes":42,"readBack":true,"verification":"content"}"""
        assertTrue(StepVerifier.verify("save_to_file", true, text).verified)
        val step = ExecutionStore.Step("1", "احفظ", "save_to_file", "{}", "مطابقة النص",
            ExecutionStore.StepState.EXECUTED, output = structure)
        val report = StepVerifier.report(ExecutionStore.Task("t", "حفظ", "o", State.VERIFYING, listOf(step)))
        assertTrue(report, report.contains("بنية PDF فقط"))
        assertTrue(report, report.contains("مطابقة النص"))
    }
}
