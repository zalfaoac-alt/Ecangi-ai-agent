package org.ecangi.agent.iaaa

import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.live.LiveExecutionJournal
import kotlin.coroutines.coroutineContext
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import org.ecangi.agent.iaaa.selfcheck.TraceRuntime
import org.ecangi.agent.iaaa.governance.ActionGate

/** Tool dispatch and authorization; uses the orchestrator's current registry and permissions. */
internal class NativeToolDispatch(
    private val activeModules: () -> ModuleRegistry?,
    private val activeTools: () -> Map<String, NativeTool>,
    private val permissionFor: (String) -> ToolPermission,
    private val authorization: ToolAuthorization,
    private val boundAuditId: String?
) {
    suspend fun executeOne(call: NativeToolCall, policy: RunPolicy): ToolExecutionRecord {
        val registry = activeModules()
        val owner = registry?.ownerOfTool(call.name)
        val journal = coroutineContext[LiveExecutionJournal]
        val record = try { TraceRuntime.dispatch(call,
            activeTools()[call.name]?.definition?.parameters) { started -> executeAuthorizedTool(call, policy, journal, started) } } catch (e: CancellationException) {
            journal?.cancelled(call.id, call.name); throw e
        }
        if (owner != null) registry.recordToolAction(owner, record.success,
            denied = record.output in setOf("FORBIDDEN", "UNKNOWN_TOOL", "MODULE_DISABLED",
                "APPROVAL_REQUIRED_OR_DENIED", "DENIED_BY_OWNER", "FINANCIAL_ACTIONS_DISABLED", "APPROVAL_PREVIEW_TOO_LARGE", ActionPolicy.URL_NOT_ALLOWED) || org.ecangi.agent.iaaa.governance.ActionGate.isRefusal(record.output))
        return record
    }
    private suspend fun observedApproval(call: NativeToolCall, args: JSONObject,
        journal: LiveExecutionJournal?): String? {
        journal?.waitingApproval(call.id, call.name); return TraceRuntime.approval(authorization.refusalCode(call,
            args))
    }
    private suspend fun executeAuthorizedTool(call: NativeToolCall, policy: RunPolicy, journal: LiveExecutionJournal?,
        started: () -> Unit): ToolExecutionRecord {
        val permission = permissionFor(call.name)
        if (!ActionGate.auditAllows(coroutineContext, boundAuditId, call.name, permission,
            org.ecangi.agent.iaaa.screen.ScreenPolicy.stopped.get()))
            return ToolExecutionRecord(call.id, call.name, false, SelfCheckBoundary.BLOCKED)
        val tool = activeTools()[call.name]
            ?: return ToolExecutionRecord(call.id, call.name, false, "UNKNOWN_TOOL")
        if (permission == ToolPermission.FORBIDDEN)
            return ToolExecutionRecord(call.id, call.name, false, "FORBIDDEN")
        val args = try { JSONObject(call.arguments) }
                   catch (_: Exception) { return ToolExecutionRecord(call.id, call.name, false,
                       "INVALID_ARGUMENT_JSON") }
        when (val gate = policy.gate(call.name, permission == ToolPermission.APPROVAL_REQUIRED, args,
            coroutineContext[org.ecangi.agent.iaaa.phone.PhoneIntents.UnattendedKey] != null)) { null -> Unit
            RunPolicy.ASK -> observedApproval(call, args, journal)?.let { return ToolExecutionRecord(call.id, call.name,
                false, it) }; else -> return ToolExecutionRecord(call.id, call.name, false, gate) }
        // After reading private material, a derived address or search query could carry that data out.
        if (policy.urlNeedsApproval(call.name, args) || policy.searchNeedsApproval(call.name, args)) {
            if (coroutineContext[SelfCheckBoundary.Key] != null) return ToolExecutionRecord(call.id, call.name, false,
                SelfCheckBoundary.BLOCKED)
            observedApproval(call,
                if (call.name == "web_search" && args.length() == 2 && args.opt("purpose") == "counter")
                JSONObject().put("query", args.opt("query")) else args, journal)?.let {
                return ToolExecutionRecord(call.id, call.name, false,
                    if (call.name == "read_web_page" && (it == "APPROVAL_REQUIRED_OR_DENIED" ||
                        it == "DENIED_BY_OWNER")) ActionPolicy.URL_NOT_ALLOWED else it) }
            if (call.name == "web_search") policy.searchApproved = true   // one «نفّذ» covers this request's searches
        }
        return try {
            if (activeTools()[call.name] !== tool || permissionFor(call.name) == ToolPermission.FORBIDDEN)
                return ToolExecutionRecord(call.id, call.name, false, "MODULE_DISABLED")
            if (!ActionGate.auditAllows(coroutineContext, boundAuditId, call.name, permission,
                org.ecangi.agent.iaaa.screen.ScreenPolicy.stopped.get())) return ToolExecutionRecord(call.id, call.name, false, SelfCheckBoundary.BLOCKED)
            journal?.started(call.id, call.name, args); started(); val output = tool.execute(args)
            ReturnedToolResult.record(call, output)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val code = "TOOL_FAILED:${e.javaClass.simpleName}"
            ToolExecutionRecord(call.id, call.name, false, code)
        }
    }
}
