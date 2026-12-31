package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.speaking
import org.ecangi.agent.iaaa.execution.ExecutionStore
import org.ecangi.agent.iaaa.execution.TaskMachine.Event
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LongTaskWordsTest {
    private fun event(kind: Event, detail: String = "") = ExecutionStore.AuditEvent(0, kind.name, "A", "B", detail)

    @Test fun aStepIsNamedAndDetailedInHisLanguage() {
        val step = ExecutionStore.Step("s", "t", "save_to_file", """{"filename":"one.txt"}""", "c")
        assertEquals("حفظ ملف", speaking("ar") { stepAction(step) })
        assertEquals("Save file", speaking("en") { stepAction(step) })
        assertEquals("\nاسم الملف: one.txt", speaking("ar") { stepDetails(step) })
        assertEquals("some new tool", stepAction(step.copy(tool = "some_new_tool")))
    }

    @Test fun whatHeDidIsSaidAndProgramNotesAreNot() {
        assertEquals("توقفت مؤقتاً بطلبك.", speaking("ar") { lastEvent(event(Event.PAUSE, "paused by the owner")) })
        val blocked = speaking("en") { lastEvent(event(Event.CANCEL, ExecutionStore.BLOCKED + " an earlier task")) }
        assertTrue(blocked.orEmpty(), "before it" in blocked.orEmpty())
        assertFalse(speaking("en") { lastEvent(event(Event.CANCEL)) } == blocked)
        assertEquals(null, lastEvent(event(Event.NEEDS_APPROVAL, "dial: runs only while you are using the phone")))
    }

    @Test fun theButtonsFollowALanguageChangedWhileEagleRuns() {
        assertEquals("Cancel", speaking("en") { LongTaskAction.CANCEL.label })
        assertEquals("إلغاء", speaking("ar") { LongTaskAction.CANCEL.label })
    }
}
