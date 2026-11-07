package org.ecangi.agent

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

/** No SMS is sent without a per-message, in-session approval and Android permission. */
class SendSMSTool(private val context: Context) : SovereignLocalTool {
    override val name = "send_sms"
    override val description = "Send SMS only after explicit approval of recipient and complete message"
    override val riskLevel = RiskLevel.HIGH_RISK
    override fun run(input: String): String = runBlocking {
        val args = JSONObject(input)
        val destination = args.getString("destination").trim()
        val body = args.getString("message")
        require(destination.matches(Regex("^\\+[1-9][0-9]{6,14}$"))) { "Recipient must be an E.164 number" }
        require(body.isNotBlank() && body.length <= 1000) { "Invalid message length" }
        check(ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) ==
            PackageManager.PERMISSION_GRANTED) { "SEND_SMS permission not granted; no message sent" }
        if (!SovereignApprovalGate.await(name, destination, body)) {
            error("APPROVAL_REJECTED: no message sent")
        }
        val token = SovereignPolicyEnforcer.recordApproved(name, destination, body)
        check(SovereignPolicyEnforcer.consume(token, name, destination, body)) {
            "SOVEREIGN_DENIED: approval record missing"
        }
        // Sending is intentionally single-shot. No automatic retry after process death.
        @Suppress("DEPRECATION")
        val manager = SmsManager.getDefault()
        val parts = manager.divideMessage(body)
        if (parts.size == 1) manager.sendTextMessage(destination, null, body, null, null)
        else manager.sendMultipartTextMessage(destination, null, parts, null, null)
        "SMS submission requested after explicit approval; carrier delivery not verified"
    }
}
