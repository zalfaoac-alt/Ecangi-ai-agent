package org.ecangi.agent.iaaa.deepmemory

import kotlinx.coroutines.sync.Mutex
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONObject
import kotlinx.coroutines.sync.withLock

/** Keeps synchronous local projections outside an active or unfinished restoration. */
internal class MemoryRestoreAccess {
    private val restore = Mutex()

    suspend inline fun <T> exclusive(block: () -> T): T = restore.withLock(action = block)

    /** The same lock guards the full native operation, not just its initial pending check. */
    fun guardTool(tool: NativeTool, pending: () -> Boolean): NativeTool = object : NativeTool {
        override val definition = tool.definition
        override suspend fun execute(arguments: JSONObject): String = localOr(pending, HELD) { tool.execute(arguments) }
    }

    private companion object {
        val HELD = ScreenPolicy.error("MEMORY_RESTORE_PENDING",
            "Memory is busy or a restore is unfinished. No memory data was read or changed by this tool.")
    }

    inline fun <T> localOr(pending: () -> Boolean, fallback: T, block: () -> T): T {
        if (!restore.tryLock()) return fallback
        return try {
            if (pending()) fallback else block()
        } finally {
            restore.unlock()
        }
    }
}
