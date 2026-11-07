package org.ecangi.agent

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.BatteryManager
import android.os.PowerManager
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject

/** Read-only access: no mutation or external transmission is performed by these methods. */
class ContactsTool(private val context: Context) {
    fun search(name: String): String {
        require(name.trim().length in 2..100) { "Contact name must contain 2-100 characters" }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED)
            return JSONObject().put("error", "READ_CONTACTS permission required").toString()
        val result = JSONArray()
        val projection = arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER)
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?",
            arrayOf("%" + name.trim().replace("%", "\\%").replace("_", "\\_") + "%"),
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC"
        )?.use { cursor ->
            while (cursor.moveToNext() && result.length() < 10) {
                result.put(JSONObject().put("name", cursor.getString(0)).put("phone", cursor.getString(1)))
            }
        }
        return JSONObject().put("contacts", result).toString()
    }
}

class DeviceStatusTool(private val context: Context) {
    fun read(): String {
        val battery = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return JSONObject()
            .put("battery_percent", battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY))
            .put("screen_interactive", power.isInteractive)
            .put("network_connected", connectivity.activeNetwork != null)
            .toString()
    }
}

/** Future mutating tools must use this gate and cannot execute on a declined or absent approval. */
interface ApprovalRequiredTool {
    val actionDescription: String
    fun executeApproved(): String
    fun requestApproval(approval: (description: String) -> Boolean): String {
        if (!approval(actionDescription)) return "DENIED: explicit approval not granted"
        return executeApproved()
    }
}
