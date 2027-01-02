package org.ecangi.agent.iaaa.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ToolFailureHistoryTest {
    @get:Rule val tmp = TemporaryFolder()
    private val build = "7.2@cdbb434508c2#159"
    private fun position() = File(tmp.newFolder(), "history.json")

    @Test fun groupsIdenticalFailureOnlyInsideTenMinutesAndOnSameBuild() {
        val file = position()
        val subject = ToolFailureHistory(file)
        subject.record("read_web_page", "TOOL_FAILED:SocketTimeoutException", build, 1_000)
        subject.record("read_web_page", """{"success":false,"httpCode":504}""", build, 600_999)
        subject.record("read_web_page", "TOOL_FAILED:SocketTimeoutException", build, 601_000)
        subject.record("read_web_page", "TOOL_FAILED:SocketTimeoutException", "7.2@cdbb434508c3#160", 601_100)
        subject.record("web_search", "TOOL_FAILED:SocketTimeoutException", build, 601_200)
        val rows = ToolFailureHistory(file).all()
        assertEquals(listOf(1, 1, 1, 2), rows.map { it.count })
        assertEquals(ToolFailureHistory.Action.SEARCH, rows.first().action)
        assertEquals(build, rows.last().build)
        assertEquals(1_000L, rows.last().first)
        assertEquals(600_999L, rows.last().last)
    }

    @Test fun excludesOnlyExplicitOwnerRefusalsStopsAndCancellations() {
        val subject = ToolFailureHistory(position())
        listOf("STOPPED_BY_OWNER", "CANCELLED", "DENIED_BY_OWNER", "APPROVAL_DENIED", "SCREEN_CONTROL_OFF")
            .forEach { code ->
                subject.record("read_web_page", "$code: text", build, 100)
                subject.record("open_app", """{"ok":false,"error":{"code":"$code","message":"Private reason"}}""", build, 300)
            }
        assertTrue(subject.all().isEmpty())
    }

    @Test fun recordsEachEagleRefusalWithItsCodeAndActionTitle() {
        val subject = ToolFailureHistory(position())
        val codes = listOf("PERMISSION_DENIED", "UNKNOWN_TOOL", "MODULE_DISABLED", "RECEIPT_INVALID")
        codes.forEachIndexed { index, code ->
            subject.record("open_app", """{"success":false,"error":{"code":"$code","message":"Sensitive detail"}}""",
                build, 100L + index)
        }
        val rows = subject.all()
        assertEquals(codes.reversed(), rows.map { it.code.name })
        assertEquals(List(4) { 1 }, rows.map { it.count })
        assertTrue(rows.all { it.action.title == "Open an app" })
    }

    @Test fun doesNotCallAnUncertainExternalEffectARefusal() {
        val subject = ToolFailureHistory(position())
        subject.record("open_app", "OUTCOME_UNKNOWN_NO_RETRY", build, 100)
        subject.record("open_app", "FORBIDDEN", build, 200)
        val rows = subject.all()
        assertEquals(ToolFailureHistory.Code.OUTCOME_UNKNOWN, rows.last().code)
        assertFalse(rows.last().code.blocked)
        assertTrue(rows.first().code.blocked)
    }

    @Test fun keepsOnlyClosedLabelsAndCodesNeverRawFailurePayload() {
        val file = position()
        val subject = ToolFailureHistory(file)
        subject.record("someone@example.test", """{"ok":false,"error":{"code":"PRIVATE_TOKEN","message":"secret body file.txt"},"url":"https://example.test/owner?token=do-not-copy"}""",
            "somebody@example.test", 100)
        subject.record("open_app", "TOOL_FAILED:SocketTimeoutException: owner note", build, 200)
        val safe = subject.all()
        assertEquals(ToolFailureHistory.Code.TOOL_FAILED, safe.last().code)
        assertEquals(ToolFailureHistory.Action.OTHER, safe.last().action)
        assertEquals("unknown", safe.last().build)
        assertEquals(ToolFailureHistory.Code.TIMEOUT, safe.first().code)
        assertFalse(file.readText().contains("secret body"))
        assertFalse(file.readText().contains("PRIVATE_TOKEN"))
        assertFalse(file.readText().contains("owner note"))
    }

    @Test fun damagedHistoryNeverLooksLikeAHealthyEmptyRecord() {
        val f = position()
        f.writeText("not json")
        assertThrows(Exception::class.java) { ToolFailureHistory(f).all() }
        assertEquals("not json", f.readText())
    }
}
