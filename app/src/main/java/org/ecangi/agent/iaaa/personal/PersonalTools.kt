package org.ecangi.agent.iaaa.personal

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract
import android.provider.ContactsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** Read-only access to the owner's calendar, contacts and recent notifications, when he has turned it on. */
class PersonalTools(private val context: Context) {
    private fun granted(p: String) = context.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun tool(name: String, description: String, schema: String, run: suspend (JSONObject) -> String) = object : NativeTool {
        override val definition = ToolDefinition(name, description, JSONObject(schema))
        override suspend fun execute(arguments: JSONObject): String =
            if (ScreenPolicy.stopped.get()) ScreenPolicy.error("STOPPED_BY_OWNER", org.ecangi.agent.iaaa.screen.EnableService.STOPPED_NOTE)
            else withContext(Dispatchers.IO) { runCatching { run(arguments) }.getOrElse { ScreenPolicy.error("UNAVAILABLE", it.javaClass.simpleName) } }
    }

    val all: List<NativeTool> = listOf(
        tool("read_calendar", "Read the owner's calendar events from a date (YYYY-MM-DD, default today) for up to 31 days.",
            """{"type":"object","properties":{"from":{"type":"string"},"days":{"type":"integer"}}}""") { a ->
            if (!granted(Manifest.permission.READ_CALENDAR)) return@tool ScreenPolicy.error("UNAVAILABLE", "Calendar permission is off.")
            val from = runCatching { LocalDate.parse(a.optString("from")) }.getOrDefault(LocalDate.now())
            val (start, end) = PersonalData.range(from, a.optInt("days", 7))
            val uri: Uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
                ContentUris.appendId(it, start); ContentUris.appendId(it, end) }.build()
            val rows = ArrayList<Triple<String, Long, Long>>(); val places = ArrayList<String>(); val allDay = HashSet<Int>()
            context.contentResolver.query(uri, arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END, CalendarContract.Instances.EVENT_LOCATION, CalendarContract.Instances.ALL_DAY), null, null,
                CalendarContract.Instances.BEGIN + " ASC")?.use { c ->
                while (c.moveToNext() && rows.size < PersonalData.MAX_ROWS) {
                    if (c.getInt(4) == 1) allDay += rows.size
                    rows += Triple(c.getString(0).orEmpty(), c.getLong(1), c.getLong(2)); places += c.getString(3).orEmpty()
                }
            }
            JSONObject().put("events", PersonalData.events(rows, places, allDay = allDay)).toString()
        },
        tool("find_contact", "Find a contact's phone numbers by name (part of the name is enough).",
            """{"type":"object","properties":{"name":{"type":"string"}},"required":["name"]}""") { a ->
            if (!granted(Manifest.permission.READ_CONTACTS)) return@tool ScreenPolicy.error("UNAVAILABLE", "Contacts permission is off.")
            val name = a.optString("name").trim()
            if (name.isEmpty()) return@tool ScreenPolicy.error("INVALID_ARGUMENT", "name is missing")
            val uri = Uri.withAppendedPath(ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI, Uri.encode(name))
            val out = JSONArray()
            context.contentResolver.query(uri, arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use { c ->
                while (c.moveToNext() && out.length() < 10) out.put(JSONObject().put("name", c.getString(0)).put("number", c.getString(1)))
            }
            JSONObject().put("contacts", out).toString()
        },
        tool("read_notifications", "Read the owner's recent phone notifications (newest first). One-time codes and banking apps are never included.",
            """{"type":"object","properties":{"limit":{"type":"integer"}}}""") { a ->
            if (!EagleNotificationListener.connected) return@tool ScreenPolicy.error("UNAVAILABLE",
                "Notification access is off. The owner must allow Eagle in Android Settings > Notification access.")
            JSONObject().put("notifications", EagleNotificationListener.recent(a.optInt("limit", 20).coerceIn(1, 50))).toString()
        }
    )
}
