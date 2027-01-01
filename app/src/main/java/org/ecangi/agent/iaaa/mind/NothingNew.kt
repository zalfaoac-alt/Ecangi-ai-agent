package org.ecangi.agent.iaaa.mind

import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolExecutionRecord

/**
 * When the mind is going round in circles (owner's rule, 1 Jan 2027: no fixed number ends his work). Work goes on for
 * as long as it brings something new. It ends after [patience] rounds in a row in which every step failed, or returned
 * only what was already known. He can stop it himself at any time, and his money limit is kept elsewhere.
 */
class NothingNew(private val patience: Int = PATIENCE) {
    private val known = HashSet<String>()
    private var fresh = false
    private var idle = 0

    /** A reading counts by what it returned; an action also by what it was asked to do. */
    fun saw(call: NativeToolCall, record: ToolExecutionRecord, reading: Boolean) {
        if (!record.success) return
        if (known.add(call.name + "\n" + (if (reading) "" else call.arguments + "\n") + record.output)) fresh = true
    }

    /** True when the round that just ended was the last one worth making. */
    fun roundEnded(): Boolean {
        idle = if (fresh) 0 else idle + 1
        fresh = false
        return idle >= patience
    }

    companion object {
        const val PATIENCE = 4
        const val REASON = "Research reached its end: the last steps brought nothing new"
    }
}
