package org.ecangi.agent.iaaa.actions

import java.util.concurrent.TimeUnit
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.TemporaryChat
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary

/** Follows one tool call from the request to its end, so that the record says who allowed it and how it ended. */
internal class ActionTrail(private val attended: Boolean, private val task: Boolean = false, val chat: String = "") :
    AbstractCoroutineContextElement(Key) {
    @Volatile private var approved = false
    /** What had been read from outside before this call, when he had not ordered it himself beforehand. */
    @Volatile var after: List<String> = emptyList()
    /** The account the call used, by the name he sees. */
    @Volatile var account = ""
        private set

    /** He pressed yes on a card shown during this call. */
    fun approved(accountName: String? = null) {
        approved = true
        accountName?.let(::used)
    }

    fun used(accountName: String) { account = accountName }

    fun source(): ActionEntry.Source = when {
        approved -> ActionEntry.Source.HIS_APPROVAL
        !attended -> ActionEntry.Source.WITHOUT_HIM
        task -> ActionEntry.Source.HIS_TASK
        else -> ActionEntry.Source.HIS_MESSAGE
    }

    companion object Key : CoroutineContext.Key<ActionTrail> {
        /**
         * Runs [work] and records how it ended. A self-check and a temporary chat leave nothing here, and a record that
         * cannot be written never changes the answer or the action.
         */
        suspend fun follow(call: NativeToolCall, permission: ToolPermission?, boundAuditId: String? = null,
                           task: Boolean = false, work: suspend () -> ToolExecutionRecord): ToolExecutionRecord {
            val context = coroutineContext
            if (!ActionEntry.kept(call.name, permission) || context[TemporaryChat.Key] != null ||
                SelfCheckBoundary.effectsBlocked(context, boundAuditId)) return work()
            val trail = ActionTrail(context[PhoneIntents.UnattendedKey] == null, task,
                context[org.ecangi.agent.iaaa.deepmemory.ChatProject]?.chat.orEmpty())
            val began = System.nanoTime()
            val at = System.currentTimeMillis()
            fun note(record: ToolExecutionRecord) = ActionLog.current?.add(ActionEntry.of(record,
                ActionEntry.json(call.arguments), permission, trail,
                ActionEntry.Companion.Time(at, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - began))))
            return try {
                withContext(trail) { work() }.also { note(it) }
            } catch (e: CancellationException) {
                note(ToolExecutionRecord(call.id, call.name, false, "STOPPED"))
                throw e
            } catch (e: Exception) {
                note(ToolExecutionRecord(call.id, call.name, false, "TOOL_FAILED"))
                throw e
            }
        }
    }
}
