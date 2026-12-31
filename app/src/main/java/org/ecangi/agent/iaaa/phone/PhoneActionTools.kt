package org.ecangi.agent.iaaa.phone

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.screen.EagleAccessibilityService
import org.ecangi.agent.iaaa.screen.ScreenModule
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
class PhoneActionTools internal constructor(private val context: Context,
                                              private val packageInstalled: (String) -> Boolean) {
    constructor(context: Context) : this(context, { name -> installed(context, name) })

    companion object {
        private val launchMutex = Mutex()

        @Suppress("DEPRECATION")
        private fun installed(context: Context, name: String): Boolean =
            try { context.packageManager.getPackageInfo(name, 0); true }
            catch (_: PackageManager.NameNotFoundException) { false }

        /** Shared observation-only handoff. Callers keep their original action and screen gates. */
        internal suspend fun requestHandoff(context: Context, intent: Intent, what: String, toolName: String,
                                            preflight: () -> String? = { null }): String =
            if (org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary.effectsBlocked(kotlin.coroutines.coroutineContext))
                ScreenPolicy.error("SELFCHECK_EFFECT_BLOCKED", "Self-Audit cannot launch another app.")
            else launchMutex.withLock {
                withContext(Dispatchers.Main.immediate) {
                    if (ScreenPolicy.stopped.get())
                        return@withContext ScreenPolicy.error("STOPPED_BY_OWNER", "Stopped by the owner.")
                    if (!PhoneIntents.allowed(toolName))
                        return@withContext ScreenPolicy.error("PERMISSION_DENIED", "The owner must be present.")
                    preflight()?.let { return@withContext it }
                    val owner = kotlin.coroutines.coroutineContext[PhoneIntents.Owner]
                    if (owner?.claimPhoneHandoff(toolName) != true)
                        return@withContext ScreenPolicy.error("PHONE_HANDOFF_ALREADY_REQUESTED",
                            "A launch was already attempted in this request. Check the app; do not retry automatically.")
                    val expected = intent.`package` ?: intent.component?.packageName ?: runCatching {
                        intent.resolveActivity(context.packageManager)?.packageName
                    }.getOrNull()
                    val service = EagleAccessibilityService.instance?.takeIf {
                        ModuleRegistry.activeOrNull()?.isEnabled(ScreenModule.ID) == true
                    }
                    val ticket = expected?.takeIf { it != "android" && it != context.packageName &&
                        !ScreenPolicy.isBlockedPackage(it) }?.let {
                        service?.phoneLaunchProbe?.begin(it, SystemClock.uptimeMillis())
                    }
                    try {
                        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        val seen = ticket?.let {
                            withTimeoutOrNull(WindowLaunchProbe.WAIT_MS) { it.observed.await() } == true
                        } == true
                        PhoneLaunchReceipt.create(what, seen)
                    } catch (_: ActivityNotFoundException) {
                        ScreenPolicy.error("UNAVAILABLE", "No app on this phone can do this ($what).")
                    } catch (_: SecurityException) {
                        ScreenPolicy.error("UNAVAILABLE", "Android did not allow this activity to start.")
                    } finally {
                        if (ticket != null) service?.phoneLaunchProbe?.end(ticket)
                    }
                }
            }
    }
    private fun tool(name: String, description: String, schema: String, run: suspend (JSONObject) -> String) = object : NativeTool {
        override val definition = ToolDefinition(name, description, JSONObject(schema))
        override suspend fun execute(arguments: JSONObject): String {
            val owner = kotlin.coroutines.coroutineContext[PhoneIntents.Owner]
            return when {
                ScreenPolicy.stopped.get() -> ScreenPolicy.error("STOPPED_BY_OWNER", org.ecangi.agent.iaaa.screen.EnableService.STOPPED_NOTE)
                // Text read from a page or file can never trigger a phone action: only the owner's own words can.
                !PhoneIntents.allowed(name) -> ScreenPolicy.error("PERMISSION_DENIED",
                    "The owner's message did not ask for this. Tell him what you would do and let him ask for it.")
                // Owner protocol: an alarm is set on his word with no confirmation and no wording check; the receipt
                // carries the exact time sent to the clock so the reply can state it.
                // Claim before calling Android. An uncertain handoff must not be retried in this request.
                name == "set_alarm" && owner?.claimAlarmDispatch() != true -> ScreenPolicy.error("PERMISSION_DENIED",
                    "This request already attempted to open the clock. Check the clock before asking for another alarm.")
                else -> run(arguments)
            }
        }
    }

    private suspend fun open(intent: Intent, what: String, toolName: String): String =
        requestHandoff(context, intent, what, toolName)

    private fun whatsappPackage(): String? =
        listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull(packageInstalled)

    private fun bad(msg: String) = ScreenPolicy.error("INVALID_ARGUMENT", msg)

    val all: List<NativeTool> = listOf(
        tool("set_alarm", "Set the exact alarm requested by the owner (24-hour time HH:MM). Use only an explicitly quoted label. A launch receipt does not verify that the clock saved it.",
            """{"type":"object","properties":{"time":{"type":"string"},"label":{"type":"string"}},"required":["time"]}""") { a ->
            val (h, m) = PhoneIntents.timeOfDay(a.optString("time")) ?: return@tool bad("time must be HH:MM")
            open(Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, h).putExtra(AlarmClock.EXTRA_MINUTES, m)
                .putExtra(AlarmClock.EXTRA_MESSAGE, a.optString("label")), "alarm $h:${"%02d".format(java.util.Locale.ROOT, m)}", "set_alarm")
        },
        tool("set_timer", "Open the clock app with a countdown timer (seconds, optional label).",
            """{"type":"object","properties":{"seconds":{"type":"integer"},"label":{"type":"string"}},"required":["seconds"]}""") { a ->
            val s = a.optInt("seconds")
            if (s !in 1..86_400) return@tool bad("seconds must be between 1 and 86400")
            open(Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, s)
                .putExtra(AlarmClock.EXTRA_MESSAGE, a.optString("label")), "timer ${s}s", "set_timer")
        },
        tool("add_calendar_event", "Open the calendar with a new event filled in (also used for reminders on a date). " +
            "start/end are local times like 2026-12-03T09:30.",
            """{"type":"object","properties":{"title":{"type":"string"},"start":{"type":"string"},"end":{"type":"string"},"location":{"type":"string"},"notes":{"type":"string"}},"required":["title","start"]}""") { a ->
            val start = PhoneIntents.epochMillis(a.optString("start"))
                ?: return@tool bad("start must be an unambiguous local time like 2026-12-03T09:30")
            val end = if (!a.has("end")) start + 60 * 60 * 1000
                else PhoneIntents.epochMillis(a.optString("end"))
                    ?: return@tool bad("end must be an unambiguous local time")
            if (end <= start) return@tool bad("end must be after start")
            open(Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                .putExtra(CalendarContract.Events.TITLE, a.optString("title"))
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
                .putExtra(CalendarContract.Events.EVENT_LOCATION, a.optString("location"))
                .putExtra(CalendarContract.Events.DESCRIPTION, a.optString("notes")), "calendar event", "add_calendar_event")
        },
        tool("compose_message", "Open WhatsApp, SMS or e-mail with a message written for the owner to check and send himself. " +
            "channel: whatsapp | sms | email. to: phone number or e-mail (may be empty).",
            """{"type":"object","properties":{"channel":{"type":"string"},"to":{"type":"string"},"text":{"type":"string"},"subject":{"type":"string"}},"required":["channel","text"]}""") { a ->
            val to = a.optString("to").trim()
            val text = a.optString("text")
            when (a.optString("channel").lowercase()) {
                "whatsapp" -> {
                    if (to.isNotBlank() && PhoneIntents.internationalDigits(to) == null)
                        return@tool bad("A valid recipient number is required when a number is supplied.")
                    val pkg = whatsappPackage() ?: return@tool ScreenPolicy.error("WHATSAPP_NOT_INSTALLED", "WhatsApp is not installed.")
                    open(Intent(Intent.ACTION_VIEW, Uri.parse(PhoneIntents.whatsappUrl(to.ifBlank { null }, text)))
                        .setPackage(pkg), "WhatsApp message", "compose_message")
                }
                "sms" -> {
                    val number = if (to.isBlank()) "" else PhoneIntents.dialDigits(to)
                        ?: return@tool bad("A valid recipient number is required when a number is supplied.")
                    open(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(number))).putExtra("sms_body", text), "SMS", "compose_message")
                }
                "email" -> open(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + Uri.encode(to)))
                    .putExtra(Intent.EXTRA_SUBJECT, a.optString("subject")).putExtra(Intent.EXTRA_TEXT, text), "e-mail", "compose_message")
                else -> bad("channel must be whatsapp, sms or email")
            }
        },
        tool("dial", "Open the phone dialer with a number typed in; the owner presses Call.",
            """{"type":"object","properties":{"number":{"type":"string"}},"required":["number"]}""") { a ->
            val n = PhoneIntents.dialDigits(a.opt("number") as? String ?: "") ?: return@tool bad("A valid phone number is required.")
            open(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(n))), "dialer", "dial")
        },
        tool("navigate", "Open maps with directions to a place or address.",
            """{"type":"object","properties":{"destination":{"type":"string"}},"required":["destination"]}""") { a ->
            val d = a.optString("destination").trim()
            if (d.isEmpty()) return@tool bad("destination is missing")
            open(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(d))), "maps", "navigate")
        },
        tool("find_nearby", "ALWAYS use this for 'nearest / near me / أقرب / قريب مني' questions: it opens the phone's map " +
            "searching that kind of place around where he is right now (pharmacy, ATM, restaurant, petrol station). Eagle " +
            "does not know his location, the map does; web search cannot know what is nearest. Report only the launch receipt; never claim a map appeared unless foreground_confirmed is true.",
            """{"type":"object","properties":{"what":{"type":"string"}},"required":["what"]}""") { a ->
            val what = a.optString("what").trim()
            if (what.isEmpty()) return@tool bad("what is missing")
            open(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(what))), "maps", "find_nearby")
        }
    )
}
