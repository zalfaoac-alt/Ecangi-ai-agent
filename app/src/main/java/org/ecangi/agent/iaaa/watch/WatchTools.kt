package org.ecangi.agent.iaaa.watch

import android.content.Context
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.diag.Stamp
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.screen.EnableService
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.json.JSONObject

/** Starts, changes, lists and stops what Eagle watches for him. Reading only: a look can never act. */
internal class WatchTools(private val store: () -> WatchStore, private val plan: () -> Unit,
                          private val now: () -> Long = System::currentTimeMillis) {
    constructor(context: Context) : this({ WatchStore.of(context) }, { WatchWorker.plan(context) })

    private fun tool(name: String, description: String, schema: String, changes: Boolean, run: (JSONObject) ->
        JSONObject) =
        object : NativeTool {
            override val definition = ToolDefinition(name, description, JSONObject(schema))
            override suspend fun execute(arguments: JSONObject): String = when {
                ScreenPolicy.stopped.get() -> ScreenPolicy.error("STOPPED_BY_OWNER", EnableService.STOPPED_NOTE)
                changes && !PhoneIntents.allowed(name) -> ScreenPolicy.error("PERMISSION_DENIED",
                    "Only the owner himself starts or stops a watch.")
                else -> run(arguments).toString()
            }
        }

    private fun wrong(why: String) = JSONObject(ScreenPolicy.error("INVALID_ARGUMENT", why))

    val all: List<NativeTool> = listOf(
        tool(START, "Watch any subject for the owner again and again and notify him only when something real " +
            "changed: a price or " +
            "rate, a deadline or date, a law, a vacancy, a page, a post, news on a topic. Unlike schedule_daily, which answers every " +
            "day whether or not anything is new. Write subject so that it can be looked up later without this chat: what exactly, " +
            "where, which currency, and a link if he gave one. tell_when is his own wish in his words (e.g. below 900 dollars); " +
            "leave it out for any change. Choose every_minutes to fit how fast the subject moves, and tell him the pace: each look " +
            "uses the model and searches once. To change a watch, pass its id from watch_list with what is new.",
            """{"type":"object","properties":{"subject":{"type":"string"},"tell_when":{"type":"string"},"every_minutes":{"type":"integer","minimum":15},"until":{"type":"string","description":"Local date, or date and time, after which it ends; leave out to go on until he stops it"},"id":{"type":"string","description":"An existing watch to change"}}}""",
            changes = true, ::start),
        tool(LIST, "What Eagle watches for the owner: each subject with its present state, when it was last looked " +
            "at and every " +
            "change since it began. Pass an id to read every change of that one.",
            """{"type":"object","properties":{"id":{"type":"string"}}}""", changes = false) { a ->
            val id = a.optString("id").trim()
            JSONObject().put("watches", JSONArray(store().all().filter { id.isEmpty() || it.id == id }.map {
                row(it, if (id.isEmpty()) SHOWN else it.history.size) }))
        },
        tool(STOP, "Stop watching one subject by its id. What was seen is kept.",
            """{"type":"object","properties":{"id":{"type":"string"}},"required":["id"]}""", changes = true) { a ->
            val ended = store().turn(a.optString("id"), on = false, now()) ?: return@tool wrong("unknown id")
            plan()
            receipt(STOP, ended.id)
        })

    private fun start(a: JSONObject): JSONObject {
        val id = a.optString("id").trim()
        val subject = a.optString("subject").trim()
        val every = if (a.has("every_minutes")) a.optInt("every_minutes", 0) else null
        val until = if (a.has("until")) end(a.optString("until").trim()) else 0L
        val old = if (id.isEmpty()) null else store().get(id) ?: return wrong("unknown id")
        return when {
            old == null && subject.isEmpty() -> wrong("subject is missing")
            every != null && every < Watch.SOONEST ->
                wrong("every_minutes is at least 15: Android wakes no app more often")
            until == null || past(until) ->
                wrong("until must be a future local date, e.g. 2027-03-31")
            else -> {
                val saved = if (old == null) store().add(subject, a.optString("tell_when").trim(), every ?: Watch.DAY,
                    until, now())
                    else store().update(id) { changed(it, a, every, until) }
                plan()
                receipt(START, checkNotNull(saved).id)
            }
        }
    }

    private fun past(until: Long) = until != 0L && until <= now()

    private fun changed(w: Watch, a: JSONObject, every: Int?, until: Long): Watch {
        val subject = a.optString("subject").trim()
        val next = w.copy(subject = subject.ifEmpty { w.subject },
            tellWhen = if (a.has("tell_when")) a.optString("tell_when").trim() else w.tellWhen,
            everyMinutes = every ?: w.everyMinutes, until = if (a.has("until")) until else w.until,
            on = true, nextAt = now(), misses = 0, turn = w.turn + 1)
        // Another subject begins anew: the old state says nothing about it.
        return if (next.subject == w.subject) next
            else next.copy(known = null, told = null, history = emptyList(), changes = 0)
    }

    /** Read back from the phone's storage: the receipt says what is really there. */
    private fun receipt(operation: String, id: String): JSONObject = store().get(id)?.let {
        row(it).put("ok", true).put("operation", operation)
            .put("note", "The first look comes within minutes when the phone is online. Android may shift a look " +
                "when the battery is saved.")
    } ?: wrong("the change could not be read back")

    private fun row(w: Watch, shown: Int = SHOWN) = JSONObject().put("id", w.id).put("subject", w.subject).put(
        "tell_when", w.tellWhen)
        .put("every_minutes", w.everyMinutes).put("on", w.on).put("state_now", w.known?.words ?: "not looked at yet")
        .put("last_look", if (w.lookedAt == 0L) "" else Stamp.full(w.lookedAt)).put("looks_without_evidence", w.misses)
        .put("until", if (w.until == 0L) "" else Stamp.full(w.until))
        .put("changes_in_all", w.changes).put("states_kept", w.history.size)
        .put("states_first_look_included", JSONArray(w.history.takeLast(shown).map { Stamp.full(it.at) + ": " +
            it.words }))

    private fun end(text: String): Long? = runCatching { LocalDateTime.parse(text) }
        .recoverCatching { LocalDate.parse(text).plusDays(1).atStartOfDay() }.getOrNull()
        ?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli()

    companion object {
        const val START = "watch_start"
        const val LIST = "watch_list"
        const val STOP = "watch_stop"
        private const val SHOWN = 30
    }
}
