package org.ecangi.agent

/** Single deterministic transition authority for persistent task state. */
object UnifiedStateMachine {
    private val edges = mapOf(
        TaskState.QUEUED to setOf(TaskState.RUNNING),
        TaskState.RUNNING to setOf(TaskState.COMPLETED, TaskState.FAILED, TaskState.QUEUED),
        TaskState.COMPLETED to emptySet(),
        TaskState.FAILED to emptySet()
    )
    fun requireTransition(from: TaskState, to: TaskState) {
        require(to in edges.getValue(from)) { "FSM_REJECTED: $from -> $to" }
    }
    fun requireVerifiedWrite(expected: String, actual: String, label: String) {
        check(expected == actual) { "READ_AFTER_WRITE_FAILED: $label" }
    }
}
