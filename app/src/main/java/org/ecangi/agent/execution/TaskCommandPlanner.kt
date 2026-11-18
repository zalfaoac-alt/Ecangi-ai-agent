package org.ecangi.agent.execution

/**
 * Fail-closed command planner: only executable, non-destructive capabilities.
 * Unknown natural-language commands are rejected, never hallucinated as complete.
 */
enum class TaskKind { SCAN_DUPLICATE_IMAGES }
data class ExecutionPlan(val kind: TaskKind, val steps: List<String>, val requiresApproval: Boolean)

object TaskCommandPlanner {
    private val duplicateCommands = setOf(
        "scan duplicate images", "find duplicate images", "find duplicate photos",
        "scan duplicates", "فحص الصور المكررة", "افحص الصور المكررة",
        "ابحث عن الصور المكررة", "كشف الصور المكررة"
    )
    fun plan(command: String): ExecutionPlan? {
        val normalized = command.trim().lowercase().replace(Regex("\\s+"), " ")
        return if (normalized in duplicateCommands)
            ExecutionPlan(TaskKind.SCAN_DUPLICATE_IMAGES,
                listOf("Query MediaStore", "Group by byte length",
                    "Stream SHA-256 for equal-sized candidates", "Report exact duplicates"), false)
        else null
    }
}
