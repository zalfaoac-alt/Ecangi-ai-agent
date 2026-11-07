package org.ecangi.agent

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Telephony
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class ToolRiskLevel { SAFE, HIGH_RISK }

/** All new local tools declare risk explicitly; never trust a model-supplied risk value. */
interface SovereignLocalTool {
    val toolName: String
    val riskLevel: ToolRiskLevel
    fun execute(arguments: JSONObject): String
}

data class PendingToolApproval(
    val id: String,
    val toolName: String,
    val arguments: String,
    val description: String
)

/**
 * No high-risk operation can run through invoke() without a matching one-use approval.
 * UI must display the exact immutable pending arguments and call approve(id) only on an
 * explicit positive tap. Rejections and backgrounding should call reject(id).
 * This class does not treat a model message as consent.
 */
class SovereignApprovalGate(private val tools: Map<String, SovereignLocalTool>) {
    private val pending = linkedMapOf<String, PendingToolApproval>()

    @Synchronized fun invoke(name: String, arguments: JSONObject): String {
        val tool = tools[name] ?: return "UNKNOWN_TOOL"
        if (tool.riskLevel == ToolRiskLevel.SAFE) return tool.execute(arguments)
        val request = PendingToolApproval(UUID.randomUUID().toString(), name, arguments.toString(),
            "Agent requests permission for $name. Details: ${arguments}")
        pending[request.id] = request
        return JSONObject().put("status", "AWAITING_USER_APPROVAL")
            .put("approval_id", request.id).put("tool", name).toString()
    }

    @Synchronized fun pendingApprovals(): List<PendingToolApproval> = pending.values.toList()

    @Synchronized fun reject(id: String): Boolean = pending.remove(id) != null

    @Synchronized fun approve(id: String): String {
        val request = pending.remove(id) ?: return "DENIED_OR_EXPIRED"
        val tool = tools[request.toolName] ?: return "UNKNOWN_TOOL"
        if (tool.riskLevel != ToolRiskLevel.HIGH_RISK) return "INVALID_APPROVAL"
        return tool.execute(JSONObject(request.arguments))
    }
}

class SendSMSTool(private val context: Context) : SovereignLocalTool {
    override val toolName = "send_sms"
    override val riskLevel = ToolRiskLevel.HIGH_RISK
    override fun execute(arguments: JSONObject): String {
        val number = arguments.getString("number").trim()
        val body = arguments.getString("message")
        require(number.matches(Regex("[+0-9() .-]{3,30}")) && body.length in 1..1600)
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED)
            return "PERMISSION_REQUIRED: SEND_SMS"
        val manager = context.getSystemService(SmsManager::class.java)
        val parts = manager.divideMessage(body)
        manager.sendMultipartTextMessage(number, null, parts, null, null)
        return "SMS_SUBMITTED_TO_ANDROID_TELEPHONY_NOT_DELIVERY_VERIFIED"
    }
}

class MakeCallTool(private val context: Context) : SovereignLocalTool {
    override val toolName = "make_call"
    override val riskLevel = ToolRiskLevel.HIGH_RISK
    override fun execute(arguments: JSONObject): String {
        val number = arguments.getString("number").trim()
        require(number.matches(Regex("[+0-9() .-]{3,30}")))
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED)
            return "PERMISSION_REQUIRED: CALL_PHONE"
        val intent = Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return "CALL_INTENT_SUBMITTED_NOT_CONNECTED_VERIFIED"
    }
}

class ReadSMSLogTool(private val context: Context) : SovereignLocalTool {
    override val toolName = "read_sms_log"
    override val riskLevel = ToolRiskLevel.SAFE
    override fun execute(arguments: JSONObject): String {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED)
            return "PERMISSION_REQUIRED: READ_SMS"
        val limit = arguments.optInt("limit", 10).coerceIn(1, 30)
        val messages = JSONArray()
        context.contentResolver.query(Telephony.Sms.Inbox.CONTENT_URI,
            arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
            null, null, Telephony.Sms.DATE + " DESC")?.use { cursor ->
            while (cursor.moveToNext() && messages.length() < limit) {
                messages.put(JSONObject().put("sender", cursor.getString(0))
                    .put("body", cursor.getString(1)).put("timestamp", cursor.getLong(2)))
            }
        }
        return JSONObject().put("messages", messages).toString()
    }
}

/** Adapter for the existing deterministic registry. */
class SovereignToolAdapter(private val delegate: SovereignLocalTool) : LocalAgentTool {
    override val name: String get() = delegate.toolName
    override val description: String get() = "Device tool: " + delegate.toolName
    override val riskLevel: ToolRiskLevel get() = delegate.riskLevel
    override fun run(input: String): String = delegate.execute(JSONObject(input))
}

class ContactsReadAdapter(private val context: Context) : LocalAgentTool {
    override val name = "contacts_search"
    override val description = "Search device contacts by name (permission required)"
    override val riskLevel = ToolRiskLevel.SAFE
    override fun run(input: String): String = ContactsTool(context).search(JSONObject(input).getString("name"))
}

class DeviceStatusAdapter(private val context: Context) : LocalAgentTool {
    override val name = "device_status"
    override val description = "Read battery, screen and connectivity state"
    override val riskLevel = ToolRiskLevel.SAFE
    override fun run(input: String): String = DeviceStatusTool(context).read()
}
