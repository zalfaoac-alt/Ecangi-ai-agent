package org.ecangi.agent.iaaa.actions

import org.ecangi.agent.iaaa.CoreEndings
import org.ecangi.agent.iaaa.ExecutionOutcomeGuard
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.execution.StepVerifier
import org.ecangi.agent.iaaa.governance.ActionGate
import org.ecangi.agent.iaaa.governance.ApprovalPolicy
import org.json.JSONObject

/** One line of the record of what Eagle did or was asked to do: who allowed it and how it ended, never its content. */
internal data class ActionEntry(
    val at: Long,
    val tool: String,
    /** The app or server it went to; empty for something on the phone itself. */
    val target: String,
    /** The account it used, by the name he sees; empty when there is none. */
    val account: String,
    val reads: Boolean,
    val source: Source,
    val end: End,
    val code: String,
    val millis: Long,
    /** Ids only: what is needed to take it back; empty when there is no way back. */
    val undo: List<String> = emptyList(),
    /** When it was taken back; 0 = it was not. */
    val undone: Long = 0,
    /** The chat whose message it came from; the words themselves stay there. */
    val chat: String = "",
    /** What had been read from outside before it, when he had not ordered it himself beforehand. */
    val after: List<String> = emptyList()
) {
    /** The same line of the record, whatever was noted on it since. */
    fun same(other: ActionEntry) = at == other.at && tool == other.tool && undo == other.undo


    /** On whose word it ran. */
    enum class Source { HIS_MESSAGE, HIS_APPROVAL, HIS_TASK, WITHOUT_HIM }

    enum class End { VERIFIED, DONE, PARTLY, UNKNOWN, FAILED, REFUSED_BY_HIM, NOT_ALLOWED, STOPPED, WAITS }

    companion object {
        private const val MOST_NAME = 60
        private val CODE = Regex("[A-Z][A-Z0-9_]{1,59}")
        private val REFUSED_CARD = setOf(ApprovalPolicy.DENIED_BY_OWNER, "DENIED_OR_TIMED_OUT")
        private val STOPPED = setOf("STOPPED", "STOPPED_BY_OWNER", "STOPPED_OR_REPEAT")

        /**
         * Everything that changes something or leaves the phone toward one of his accounts, and every look at his
         * private data. Public reading (web, clock, arithmetic) is not an action and would bury the rest.
         */
        fun kept(tool: String, permission: ToolPermission?): Boolean =
            ExecutionOutcomeGuard.isAction(tool, permission) || ActionGate.categoryOf(tool) in PRIVATE

        private val PRIVATE = setOf(ActionGate.Category.PRIVATE_READ, ActionGate.Category.OWNER_CONNECTOR)

        /** When it began, and how long it took. */
        class Time(val at: Long, val millis: Long)

        fun of(record: ToolExecutionRecord, arguments: JSONObject?, permission: ToolPermission?, trail: ActionTrail,
               time: Time): ActionEntry {
            val receipt = json(record.output)
            val code = code(record, receipt)
            val reads = receipt?.opt("read_only") == true || !ExecutionOutcomeGuard.isAction(record.name, permission)
            return ActionEntry(time.at, record.name, target(receipt, arguments), trail.account.take(MOST_NAME), reads,
                trail.source(), end(record, code, reads, arguments), code, time.millis,
                if (reads) emptyList() else ActionUndo.reference(record, arguments), chat = trail.chat,
                after = if (reads) emptyList() else trail.after)
        }

        private fun end(record: ToolExecutionRecord, code: String, reads: Boolean, arguments: JSONObject?): End = when {
            code in REFUSED_CARD -> End.REFUSED_BY_HIM
            code in STOPPED -> End.STOPPED
            code == org.ecangi.agent.iaaa.waiting.WaitingActions.CODE -> End.WAITS
            CoreEndings.refused(record.output) -> End.NOT_ALLOWED
            reads -> if (record.success) End.DONE else End.FAILED
            json(record.output)?.opt("result_type") == "OUTCOME_UNKNOWN" -> End.UNKNOWN
            else -> when (ExecutionOutcomeGuard.verdict(record, arguments).status) {
                StepVerifier.Status.VERIFIED -> End.VERIFIED
                StepVerifier.Status.EXECUTED -> End.DONE
                StepVerifier.Status.PARTIAL -> End.PARTLY
                StepVerifier.Status.UNCONFIRMED -> End.UNKNOWN
                StepVerifier.Status.FAILED -> End.FAILED
            }
        }

        private fun code(record: ToolExecutionRecord, receipt: JSONObject?): String {
            if (record.success) return ""
            val said = receipt?.optJSONObject("error")?.optString("code")?.ifBlank { null }
                ?: receipt?.optString("error_code")?.ifBlank { null } ?: record.output.substringBefore(':')
            // A server's or a tool's free words never enter the record.
            return said.takeIf(CODE::matches) ?: "OTHER"
        }

        private fun target(receipt: JSONObject?, arguments: JSONObject?): String {
            val app = receipt?.optString("toolkit").orEmpty().ifBlank { arguments?.optString("toolkit").orEmpty() }
            val server = receipt?.optString("server").orEmpty().ifBlank { arguments?.optString("server").orEmpty() }
            return app.ifBlank { server }.filterNot { it.isISOControl() || Character.getType(
                it) == Character.FORMAT.toInt() }
                .take(MOST_NAME)
        }

        fun json(text: String): JSONObject? = runCatching { JSONObject(text) }.getOrNull()
    }
}
