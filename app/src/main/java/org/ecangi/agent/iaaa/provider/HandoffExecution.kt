package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTransportRetry
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.execution.ExecutionPolicy
import org.json.JSONArray

/** Derive a continuation capability from native execution state, not model-supplied claims. */
internal object HandoffExecution {
    private fun idempotentRead(name: String, permissionFor: (String) -> ToolPermission): Boolean =
        permissionFor(name) == ToolPermission.READ_ONLY && ExecutionPolicy.levelOf(name) == ExecutionPolicy.Level.READ

    private fun scope(messages: JSONArray, definitions: JSONArray, records: List<ToolExecutionRecord>,
                      permissionFor: (String) -> ToolPermission): HandoffReadScope? {
        if (!DynamicProviderRoute.hasToolHistory(messages) ||
            records.any { !idempotentRead(it.name, permissionFor) && it.actionVerdict?.verified != true }) return null
        val ids = records.map { it.id }.toSet()
        val readOnly = records.all { idempotentRead(it.name, permissionFor) }
        return if (ids.size != records.size) null
            else verifiedScope(messages, definitions, ids, permissionFor, readOnly)
    }

    private fun verifiedScope(messages: JSONArray, definitions: JSONArray, ids: Set<String>,
                              permissionFor: (String) -> ToolPermission, readOnly: Boolean): HandoffReadScope? {
        val names = (0 until definitions.length()).mapNotNull {
            definitions.optJSONObject(it)?.optJSONObject("function")?.optString("name")
        }.filter { idempotentRead(it, permissionFor) }.toSet()
        return HandoffReadScope(messages.toString(), names, ids, readOnly).takeIf { it.valid(messages) }
    }

    data class Request(val messages: JSONArray, val definitions: JSONArray, val choice: String)

    suspend fun complete(provider: LLMProvider, request: Request, records: List<ToolExecutionRecord>,
                         permissionFor: (String) -> ToolPermission): ModelTurn {
        val (messages, definitions, choice) = request
        val words = kotlin.coroutines.coroutineContext[org.ecangi.agent.iaaa.phone.PhoneIntents.Owner]?.text.orEmpty()
        return ContextFit.complete(messages, words) { send(provider, Request(it, definitions, choice), records, permissionFor) }
    }

    private suspend fun send(provider: LLMProvider, request: Request, records: List<ToolExecutionRecord>,
                             permissionFor: (String) -> ToolPermission): ModelTurn {
        val (messages, definitions, choice) = request
        val grant = scope(messages, definitions, records, permissionFor)
        return if (grant == null) ModelTransportRetry.complete(provider, messages, definitions, choice)
        else withContext(grant) { ModelTransportRetry.complete(provider, messages, definitions, choice) }
    }
}
