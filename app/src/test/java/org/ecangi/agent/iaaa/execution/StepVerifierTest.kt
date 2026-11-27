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
        assertTrue(StepVerifier.verify("arithmetic", true, "42").ok)
        assertTrue(StepVerifier.verify("save_to_file", true, """{"saved":true,"filename":"phones.md"}""").ok)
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
}
