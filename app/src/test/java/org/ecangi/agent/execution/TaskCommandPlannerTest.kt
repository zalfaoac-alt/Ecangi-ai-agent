package org.ecangi.agent.execution

import org.junit.Assert.*
import org.junit.Test

class TaskCommandPlannerTest {
    @Test fun recognizesSupportedEnglishCommand() {
        val plan = TaskCommandPlanner.plan("  Scan   Duplicate Images ")
        assertNotNull(plan)
        assertEquals(TaskKind.SCAN_DUPLICATE_IMAGES, plan!!.kind)
        assertFalse(plan.requiresApproval)
        assertEquals(4, plan.steps.size)
    }
    @Test fun recognizesSupportedArabicCommand() {
        assertEquals(TaskKind.SCAN_DUPLICATE_IMAGES,
            TaskCommandPlanner.plan("افحص الصور المكررة")?.kind)
    }
    @Test fun rejectsDestructiveOrUnknownInstructions() {
        for (command in listOf("delete all photos", "send an SMS", "tap accept",
            "scan duplicates and delete", "", "pay now")) {
            assertNull(command, TaskCommandPlanner.plan(command))
        }
    }
}
