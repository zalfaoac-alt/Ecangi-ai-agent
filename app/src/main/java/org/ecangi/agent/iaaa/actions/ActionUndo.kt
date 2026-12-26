package org.ecangi.agent.iaaa.actions

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.governance.ApprovalPolicy
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.json.JSONObject

/**
 * Takes back what Eagle did, one action at a time, from the record of actions. Each way back reads the result again and
 * says UNDONE only when it saw it; what has no way back is said to have none.
 */
internal class ActionUndo(
    private val log: ActionLog?, private val ways: Map<String, suspend (List<String>) -> Outcome>
) {
    enum class Outcome {
        UNDONE,
        /** It already rang, started, was changed or removed since: nothing was touched. */
        TOO_LATE,
        /** Tried, and the result is not what it should be. */
        FAILED,
        /** There is no way back inside Eagle. */
        NOT_POSSIBLE,
        /** Nothing was done that could be taken back. */
        NOTHING
    }

    class Result(val outcome: Outcome, val entry: ActionEntry?)

    fun possible(entry: ActionEntry): Boolean = entry.undone == 0L && entry.undo.isNotEmpty() && entry.tool in ways

    /** The last thing that changed something, whether or not it can be taken back: never an older one in its place. */
    suspend fun last(): Result {
        val entry = log?.all()?.firstOrNull(::changed) ?: return Result(Outcome.NOTHING, null)
        return Result(undo(entry), entry)
    }

    private fun changed(e: ActionEntry) = !e.reads && e.undone == 0L && e.tool != TOOL && e.end in HAPPENED &&
        !ApprovalPolicy.opensOnly(e.tool)

    suspend fun undo(entry: ActionEntry): Outcome = ONE.withLock {
        // Read again: the same line may have been taken back from the chat a moment ago.
        val now = log?.all()?.firstOrNull { it.same(entry) } ?: return Outcome.TOO_LATE
        if (now.undone != 0L) return Outcome.TOO_LATE
        val way = ways[now.tool]?.takeIf { now.undo.isNotEmpty() } ?: return Outcome.NOT_POSSIBLE
        val outcome = try { way(now.undo) } catch (e: CancellationException) { throw e } catch (_: Exception) { Outcome.FAILED }
        if (outcome == Outcome.UNDONE) log.undone(now, System.currentTimeMillis())
        outcome
    }

    /** The same from the chat, when he asks for it in his own words. */
    class Tool(private val undo: () -> ActionUndo) : NativeTool {
        override val definition = ToolDefinition(TOOL, "Take back the last thing Eagle did, when the owner asks for it " +
            "(\"undo that\"). Works for a reminder, a daily task, a cancelled reminder, a saved or forgotten memory, " +
            "night work, and a long task that has not started. It undoes the last action only; call it again only if he " +
            "asks for the one before too. Say it was undone only when outcome is UNDONE.",
            JSONObject("""{"type":"object","properties":{}}"""))

        override suspend fun execute(arguments: JSONObject): String {
            val result = undo().last()
            val said = JSONObject().put("ok", result.outcome == Outcome.UNDONE).put("outcome", result.outcome.name)
            result.entry?.let { said.put("action", it.tool) }
            return if (result.outcome == Outcome.UNDONE) said.toString()
                else JSONObject(ScreenPolicy.error("NOT_UNDONE", EXPLAIN.getValue(result.outcome)))
                    .put("outcome", result.outcome.name).put("action", result.entry?.tool ?: JSONObject.NULL).toString()
        }
    }

    companion object {
        const val TOOL = "undo_last_action"
        private val ONE = Mutex()
        private val HAPPENED = setOf(ActionEntry.End.VERIFIED, ActionEntry.End.DONE, ActionEntry.End.PARTLY,
            ActionEntry.End.UNKNOWN)
        private val ID = Regex("[A-Za-z0-9_-]{1,80}")
        private val EXPLAIN = mapOf(
            Outcome.TOO_LATE to "It already happened, started or was changed since. Nothing was touched.",
            Outcome.FAILED to "Tried, but the result could not be confirmed. Tell him to check it.",
            Outcome.NOT_POSSIBLE to "Eagle cannot take this action back. Tell him where he can change it himself.",
            Outcome.NOTHING to "No action of Eagle's is recorded that could be taken back.")

        /** Pure: what is needed to take this call back later, only ids; empty when there is no way back. */
        fun reference(record: ToolExecutionRecord, arguments: JSONObject?): List<String> {
            val receipt = ActionEntry.json(record.output)
            if (!record.success || receipt == null) return emptyList()
            val ids = when (record.name) {
                // A moved reminder does not say where it was, so moving has no way back.
                "remind_at" -> if (arguments?.optString("id").isNullOrBlank()) listOf(receipt.optString("id")) else emptyList()
                "schedule_daily", "cancel_schedule" -> listOf(receipt.optString("id"))
                "remember" -> listOf(receipt.optString("id")) + strings(receipt.optJSONArray("replaced"))
                "forget" -> strings(receipt.optJSONArray("ids"))
                "overnight_add" -> if (arguments?.has("resume_task_id") == true) emptyList() else listOf(receipt.optString("task_id"))
                "task_start" -> listOf(receipt.optString("taskId"))
                else -> emptyList()
            }
            return ids.takeIf { it.size <= MOST_IDS && it.all(ID::matches) }.orEmpty()
        }

        private const val MOST_IDS = 50
        private fun strings(array: JSONArray?) = List(array?.length() ?: 0) { array!!.optString(it) }
    }
}
