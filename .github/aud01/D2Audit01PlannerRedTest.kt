package org.ecangi.agent.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.execution.ExecutionModule
import org.ecangi.agent.iaaa.execution.ExecutionTasks
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class D2Audit01PlannerRedTest : InstrumentationBase() {
    @Test fun mismatchedArithmeticIsNotSavedAsAnExecutableOwnerPlan() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = ExecutionTasks.store(context)
        val prior = store.all().map { it.id }.toSet()
        val owner = "Start a task to multiply 17 by 21"
        val proposed = JSONObject("""{"goal":"Multiply 17 by 21","steps":[{"title":"Multiply 17 by 21","tool":"arithmetic","args":{"operation":"add","a":17,"b":21},"check":"exact product"}]}""")
        try {
            val tool = ExecutionModule(context).tools.single { it.definition.name == "task_start" }
            val answer = withContext(PhoneIntents.Owner(owner)) { JSONObject(tool.execute(proposed)) }
            val created = store.all().filterNot { it.id in prior }
            assertFalse("Contradictory plan must not be queued with its misleading title. Receipt: $answer",
                created.any { t -> t.steps.any { JSONObject(it.args).optString("operation") == "add" } })
        } finally {
            store.all().filterNot { it.id in prior }.forEach { store.delete(it.id) }
        }
    }
}
