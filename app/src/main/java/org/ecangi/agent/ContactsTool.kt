package org.ecangi.agent
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject

class ContactsTool(private val context: Context) : SovereignLocalTool {
    override val name = "contacts_read"
    override val description = "Search contacts after explicit approval"
    override val riskLevel = RiskLevel.HIGH_RISK
    override suspend fun run(input: String): String {
        val args = JSONObject(input)
        val query = args.getString("query").trim()
        require(query.length in 2..100)
        check(ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED) { "Contacts permission not granted" }
        val token = args.optString("_sovereignApprovalToken")
        check(SovereignPolicyEnforcer.consume(token, name, query, "CONTACTS:" + query)) {
            "SOVEREIGN_DENIED: approval missing"
        }
        val result = JSONArray()
        val columns = arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER)
        context.contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, columns,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?",
            arrayOf("%" + query + "%"), null)?.use { cursor ->
            while (cursor.moveToNext() && result.length() < 20) {
                result.put(JSONObject().put("name", cursor.getString(0)).put("number", cursor.getString(1)))
            }
        }
        return result.toString()
    }
}
