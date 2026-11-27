package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.ecangi.agent.iaaa.governance.ActionGate
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ExecutionModuleTest {
    @Test fun theChatIsToldExactlyWhatWaitsForHim() {
        val t = ExecutionStore.Task("id", "g", "o", State.WAITING_FOR_APPROVAL, listOf(
            ExecutionStore.Step("1", "ابحث", "web_search", "{}", "c"), ExecutionStore.Step("2", "احفظ", "save_to_file", "{}", "c"),
            ExecutionStore.Step("3", "اتصل", "dial", "{}", "c")))
        val j = JSONObject(ExecutionModule.summary(t))
        val steps = j.getJSONArray("steps")
        assertEquals("none", steps.getJSONObject(0).getString("approval"))
        assertEquals("once for the task", steps.getJSONObject(1).getString("approval"))
        assertEquals("each time", steps.getJSONObject(2).getString("approval"))
        assertTrue(j.getString("note").contains("Nothing runs until the owner approves"))
    }

    @Test fun aTaskStartsOnlyFromHisOwnWordsAndCannotStartTasks() {
        assertEquals(ActionGate.Category.DEVICE_REVERSIBLE, ActionGate.categoryOf("task_start"))
        assertTrue(PhoneIntents.ownerAsked("task_start", PhoneIntents.Owner("ابحثلي عن أسعار التلفونات بالخلفية واحفظ تقرير")))
        assertTrue(PhoneIntents.ownerAsked("task_start", PhoneIntents.Owner("make this a task: compare 3 laptops")))
        assertFalse(PhoneIntents.ownerAsked("task_start", PhoneIntents.Owner("هذا مهمّ جداً، شو رأيك؟")))
        assertFalse(PhoneIntents.ownerAsked("task_start", PhoneIntents.Owner("what's the most important task today?")))
        assertFalse(PhoneIntents.ownerAsked("task_start", PhoneIntents.Owner("عندي مهمة بكرا بالشغل")))
        assertNull(ExecutionPolicy.levelOf("task_start"))                       // a task never plans another task
    }
}
