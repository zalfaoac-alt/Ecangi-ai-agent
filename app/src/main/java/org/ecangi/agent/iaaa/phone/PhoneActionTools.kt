package org.ecangi.agent.iaaa.phone

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONObject

/**
 * Alarm, timer, calendar event, message, call and directions, done the way Gemini does them on Android:
 * the phone's own app opens with everything filled in. Messages, calls and calendar events wait for the owner
 * to press send / call / save. An alarm or timer is usually set at once by the clock app (Android decides this);
 * it runs only when his own words asked for it, and it is reversible in the clock app. Nothing is sent by Eagle.
 */
class PhoneActionTools(private val context: Context) {
    private fun tool(name: String, description: String, schema: String, run: (JSONObject) -> String) = object : NativeTool {
        override val definition = ToolDefinition(name, description, JSONObject(schema))
        override suspend fun execute(arguments: JSONObject): String {
            val owner = kotlin.coroutines.coroutineContext[PhoneIntents.Owner]
            return when {
                ScreenPolicy.stopped.get() -> ScreenPolicy.error("STOPPED_BY_OWNER", org.ecangi.agent.iaaa.screen.EnableService.STOPPED_NOTE)
                // Text read from a page or file can never trigger a phone action: only the owner's own words can.
                !PhoneIntents.allowed(name) -> ScreenPolicy.error("PERMISSION_DENIED",
                    "The owner's message did not ask for this. Tell him what you would do and let him ask for it.")
                name == "set_alarm" && PhoneIntents.alarmNeedsOffer(owner) &&
                    PhoneIntents.timeOfDay(arguments.optString("time")) != null -> {
                    // EAG-023: no guessing. Record ONE offer for exactly these arguments; only a plain yes next approves it.
                    val t = PhoneIntents.timeOfDay(arguments.optString("time"))!!
                    PendingAlarm.offer(t, arguments.opt("label"), owner!!.text)
                    val shown = "%02d:%02d".format(t.first, t.second) + ((arguments.opt("label") as? String)?.takeIf { it.isNotBlank() }?.let { " «$it»" } ?: "")
                    ScreenPolicy.error("CONFIRMATION_REQUIRED", "No alarm was sent. Ask the owner exactly: set an alarm at $shown? " +
                        "Only a plain yes in his next message sets this one alarm, once.")
                }
                name == "set_alarm" && !PhoneIntents.alarmArgumentsAllowed(
                    owner,
                    arguments.opt("time") as? String, arguments.opt("label")
                ) -> ScreenPolicy.error("PERMISSION_DENIED",
                    "Ask the owner to state the exact alarm time and, if wanted, give the label in quotes. No alarm was sent to the clock.")
                // Claim before calling Android. An uncertain handoff must not be retried in this request.
                name == "set_alarm" && owner?.claimAlarmDispatch() != true -> ScreenPolicy.error("PERMISSION_DENIED",
                    "This request already attempted to open the clock. Check the clock before asking for another alarm.")
                // An approval by offer is spent here, once, before Android is called: a second yes finds nothing.
                name == "set_alarm" && PhoneIntents.alarmOnlyByOffer(owner) &&
                    !PendingAlarm.consume(owner, PhoneIntents.timeOfDay(arguments.optString("time")), arguments.opt("label")) ->
                    ScreenPolicy.error("PERMISSION_DENIED", "This approval was already used or has expired. No alarm was sent.")
                else -> run(arguments)
            }
        }
    }

    private fun open(intent: Intent, what: String,
                     note: String = "The app is open with the details filled in; the owner confirms there."): String = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        JSONObject().put("opened", what).put("note", note).toString()
    } catch (_: ActivityNotFoundException) {
        ScreenPolicy.error("UNAVAILABLE", "No app on this phone can do this ($what).")
    }

    private fun bad(msg: String) = ScreenPolicy.error("INVALID_ARGUMENT", msg)

    val all: List<NativeTool> = listOf(
        tool("set_alarm", "Set the exact alarm requested by the owner (24-hour time HH:MM). Use only an explicitly quoted label. The clock may save it immediately.",
            """{"type":"object","properties":{"time":{"type":"string"},"label":{"type":"string"}},"required":["time"]}""") { a ->
            val (h, m) = PhoneIntents.timeOfDay(a.optString("time")) ?: return@tool bad("time must be HH:MM")
            open(Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, h).putExtra(AlarmClock.EXTRA_MINUTES, m)
                .putExtra(AlarmClock.EXTRA_MESSAGE, a.optString("label")), "alarm $h:${"%02d".format(m)}",
                "The clock app usually saves the alarm at once; the owner can change or delete it there.")
        },
        tool("set_timer", "Open the clock app with a countdown timer (seconds, optional label).",
            """{"type":"object","properties":{"seconds":{"type":"integer"},"label":{"type":"string"}},"required":["seconds"]}""") { a ->
            val s = a.optInt("seconds")
            if (s !in 1..86_400) return@tool bad("seconds must be between 1 and 86400")
            open(Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, s)
                .putExtra(AlarmClock.EXTRA_MESSAGE, a.optString("label")), "timer ${s}s",
                "The clock app usually starts the timer at once; the owner can stop it there.")
        },
        tool("add_calendar_event", "Open the calendar with a new event filled in (also used for reminders on a date). " +
            "start/end are local times like 2026-12-03T09:30.",
            """{"type":"object","properties":{"title":{"type":"string"},"start":{"type":"string"},"end":{"type":"string"},"location":{"type":"string"},"notes":{"type":"string"}},"required":["title","start"]}""") { a ->
            val start = PhoneIntents.epochMillis(a.optString("start")) ?: return@tool bad("start must look like 2026-12-03T09:30")
            val end = PhoneIntents.epochMillis(a.optString("end")) ?: (start + 60 * 60 * 1000)
            open(Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                .putExtra(CalendarContract.Events.TITLE, a.optString("title"))
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
                .putExtra(CalendarContract.Events.EVENT_LOCATION, a.optString("location"))
                .putExtra(CalendarContract.Events.DESCRIPTION, a.optString("notes")), "calendar event")
        },
        tool("compose_message", "Open WhatsApp, SMS or e-mail with a message written for the owner to check and send himself. " +
            "channel: whatsapp | sms | email. to: phone number or e-mail (may be empty).",
            """{"type":"object","properties":{"channel":{"type":"string"},"to":{"type":"string"},"text":{"type":"string"},"subject":{"type":"string"}},"required":["channel","text"]}""") { a ->
            val to = a.optString("to").trim()
            val text = a.optString("text")
            when (a.optString("channel").lowercase()) {
                "whatsapp" -> open(Intent(Intent.ACTION_VIEW, Uri.parse(PhoneIntents.whatsappUrl(to.ifBlank { null }, text))), "WhatsApp message")
                "sms" -> open(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(to))).putExtra("sms_body", text), "SMS")
                "email" -> open(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + Uri.encode(to)))
                    .putExtra(Intent.EXTRA_SUBJECT, a.optString("subject")).putExtra(Intent.EXTRA_TEXT, text), "e-mail")
                else -> bad("channel must be whatsapp, sms or email")
            }
        },
        tool("dial", "Open the phone dialer with a number typed in; the owner presses Call.",
            """{"type":"object","properties":{"number":{"type":"string"}},"required":["number"]}""") { a ->
            val n = a.optString("number").filter { it.isDigit() || it == '+' }
            if (n.length < 3) return@tool bad("number is missing")
            open(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(n))), "dialer")
        },
        tool("navigate", "Open maps with directions to a place or address.",
            """{"type":"object","properties":{"destination":{"type":"string"}},"required":["destination"]}""") { a ->
            val d = a.optString("destination").trim()
            if (d.isEmpty()) return@tool bad("destination is missing")
            open(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(d))), "maps")
        },
        tool("find_nearby", "ALWAYS use this for 'nearest / near me / أقرب / قريب مني' questions: it opens the phone's map " +
            "searching that kind of place around where he is right now (pharmacy, ATM, restaurant, petrol station). Eagle " +
            "does not know his location, the map does; web search cannot know what is nearest. After it, say the map is open.",
            """{"type":"object","properties":{"what":{"type":"string"}},"required":["what"]}""") { a ->
            val what = a.optString("what").trim()
            if (what.isEmpty()) return@tool bad("what is missing")
            open(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(what))), "maps")
        }
    )
}
