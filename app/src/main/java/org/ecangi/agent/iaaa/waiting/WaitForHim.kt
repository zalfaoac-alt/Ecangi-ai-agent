package org.ecangi.agent.iaaa.waiting

import kotlin.coroutines.coroutineContext
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolAuthorization
import org.ecangi.agent.iaaa.actions.ActionTrail
import org.ecangi.agent.iaaa.governance.ApprovalPolicy
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONObject

/** The approval of work done in his absence: there is nobody to ask, so the act is kept for him and not done. */
internal class WaitForHim(private val waiting: WaitingActions) : ToolAuthorization {
    /** How many acts this run left for him. */
    @Volatile var kept = 0
        private set

    override suspend fun approved(call: NativeToolCall, arguments: JSONObject): Boolean = false

    override suspend fun refusalCode(call: NativeToolCall, arguments: JSONObject): String {
        val kept = if (!ApprovalPolicy.canWait(call.name)) null else waiting.add(call.name, arguments,
            coroutineContext[PhoneIntents.Owner]?.text.orEmpty(), coroutineContext[ActionTrail]?.after.orEmpty())
        if (kept == null) return "APPROVAL_REQUIRED_OR_DENIED"
        this.kept++
        return WaitingActions.CODE
    }
}
