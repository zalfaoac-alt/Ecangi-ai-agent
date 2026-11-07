package org.ecangi.agent

import android.content.Context
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

/** Opens the Android dialer only after explicit approval; never initiates a call silently. */
class MakeCallTool(private val context: Context) : SovereignLocalTool {
    override val name = "make_call"
    override val description = "Open dialer for an approved number; user must still tap Call"
    override val riskLevel = RiskLevel.HIGH_RISK
    override fun run(input: String): String = runBlocking {
        val destination = JSONObject(input).getString("destination").trim()
        require(destination.matches(Regex("^\\+[1-9][0-9]{6,14}$"))) { "Invalid E.164 destination" }
        check(SovereignApprovalGate.await(name, destination, "Open dialer for this number")) {
            "APPROVAL_REJECTED: dialer not opened"
        }
        val token = SovereignPolicyEnforcer.recordApproved(name, destination, "Open dialer for this number")
        check(SovereignPolicyEnforcer.consume(token, name, destination, "Open dialer for this number")) {
            "SOVEREIGN_DENIED: approval missing"
        }
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$destination")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        "Dialer opened after approval; no phone call initiated automatically"
    }
}
