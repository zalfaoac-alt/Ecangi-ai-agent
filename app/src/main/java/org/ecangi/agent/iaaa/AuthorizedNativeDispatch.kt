package org.ecangi.agent.iaaa

import kotlinx.coroutines.CancellationException
import kotlin.coroutines.coroutineContext
import org.ecangi.agent.iaaa.deepmemory.MemorySwitch
import org.ecangi.agent.iaaa.governance.ActionGate
import org.ecangi.agent.iaaa.live.LiveExecutionJournal
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import org.ecangi.agent.iaaa.selfcheck.TraceRuntime
import org.json.JSONObject

/** One authorized native dispatch. The orchestrator owns the live tool and permission lookups. */
internal class AuthorizedNativeDispatch(
    private val activeTools: () -> Map<String, NativeTool>,
    private val permissionFor: (String) -> ToolPermission,
    private val authorization: ToolAuthorization,
    private val boundAuditId: String?
) {
    suspend fun execute(call: NativeToolCall, policy: RunPolicy, journal: LiveExecutionJournal?,
        started: () -> Unit): ToolExecutionRecord {
        val permission = permissionFor(call.name)
        if (!ActionGate.auditAllows(coroutineContext, boundAuditId, call.name, permission,
            org.ecangi.agent.iaaa.screen.ScreenPolicy.stopped.get()))
            return ToolExecutionRecord(call.id, call.name, false, SelfCheckBoundary.BLOCKED)
        val tool = activeTools()[call.name]
            ?: return ToolExecutionRecord(call.id, call.name, false, "UNKNOWN_TOOL")
        if (permission == ToolPermission.FORBIDDEN)
            return ToolExecutionRecord(call.id, call.name, false, "FORBIDDEN")
        val input = ToolInput.read(call.arguments, tool.definition.parameters)
        val args = input.arguments ?: return ToolExecutionRecord(call.id, call.name, false, input.refusal)
        val request = coroutineContext[org.ecangi.agent.iaaa.mind.OwnerRequest]
        val before = policy.readBefore()
        if (before.isNotEmpty()) request?.readFromOutside()
        val ordered = request?.ordered(call.name) == true
        if (!ordered) coroutineContext[org.ecangi.agent.iaaa.actions.ActionTrail]?.after = before
        when (val gate = policy.gate(call.name, permission == ToolPermission.APPROVAL_REQUIRED, args,
            coroutineContext[org.ecangi.agent.iaaa.phone.PhoneIntents.UnattendedKey] != null, ordered)) { null -> Unit
            RunPolicy.ASK -> TraceRuntime.observedApproval(authorization, call, args, journal)?.let {
                return ToolExecutionRecord(call.id, call.name,
                false, it) }; else -> return ToolExecutionRecord(call.id, call.name, false, gate) }
        // After reading private material, a derived address or search query could carry that data out.
        if (policy.urlNeedsApproval(call.name, args) || policy.searchNeedsApproval(call.name, args)) {
            if (coroutineContext[SelfCheckBoundary.Key] != null) return ToolExecutionRecord(call.id, call.name, false,
                SelfCheckBoundary.BLOCKED)
            TraceRuntime.observedApproval(authorization, call,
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
                org.ecangi.agent.iaaa.screen.ScreenPolicy.stopped.get())) return ToolExecutionRecord(
                    call.id, call.name, false, SelfCheckBoundary.BLOCKED)
            ActionGate.strictLocalRefusal(call.id, call.name)?.let { return it }
            // Approval and other checks may suspend: revalidate before marking an effect started.
            requireDispatchAuthority()
            val memoryPermit = coroutineContext[MemorySwitch.Permit]
            if (!MemorySwitch.permits(memoryPermit, call.name))
                ToolExecutionRecord(call.id, call.name, false, MemorySwitch.REVOKED)
            else {
                journal?.started(call.id, call.name, args); started(); val output = tool.execute(args)
                if (permission == ToolPermission.READ_ONLY && !MemorySwitch.permits(memoryPermit, call.name))
                    ToolExecutionRecord(call.id, call.name, false, MemorySwitch.REVOKED)
                else ReturnedToolResult.record(call, output)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val code = "TOOL_FAILED:${e.javaClass.simpleName}"
            ToolExecutionRecord(call.id, call.name, false, code)
        }
    }
}
