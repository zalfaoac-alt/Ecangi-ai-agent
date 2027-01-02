package org.ecangi.agent.iaaa.watch

import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.execution.StepVerifier
import org.ecangi.agent.iaaa.governance.ApprovalPolicy
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WatchToolsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val store by lazy { WatchStore(File(tmp.root, "watches.json")) }
    private var planned = 0
    private val tools by lazy { WatchTools({ store }, { planned++ }, { 1000 }).all.associateBy { it.definition.name } }
    private fun run(name: String, vararg args: Pair<String, Any>, owner: Boolean = true) = runBlocking {
        withContext(if (owner) PhoneIntents.Owner("watch it") else PhoneIntents.Unattended) {
            JSONObject(tools.getValue(name).execute(JSONObject(args.toMap()))) }
    }

    @Test fun aWatchBeginsIsListedChangesAndStops() {
        val made = run("watch_start", "subject" to "gold", "tell_when" to "below 2000", "every_minutes" to 60)
        val id = made.getString("id")
        assertEquals(listOf("gold", "below 2000", true), listOf(made.get("subject"), made.get("tell_when"),
            made.get("on")))
        store.update(id) { it.copy(known = WatchState("2600"), history = listOf(WatchState("2600"))) }
        assertEquals("2600", run("watch_list").getJSONArray("watches").getJSONObject(0).getString("state_now"))
        run("watch_start", "id" to id, "every_minutes" to 120)
        assertEquals("the same subject keeps what was seen", "2600", store.get(id)?.known?.words)
        run("watch_start", "id" to id, "subject" to "silver")
        assertNull("another subject begins anew", store.get(id)?.known)
        assertFalse(run("watch_stop", "id" to id).getBoolean("on"))
        assertEquals(4, planned)
    }

    @Test fun badRequestsSaveNothing() {
        listOf(run("watch_start"), run("watch_start", "subject" to "x", "every_minutes" to 3),
            run("watch_stop", "id" to "no"),
            run("watch_start", "subject" to "x", "until" to "soon"),
                run("watch_start", "subject" to "x", "until" to "1969-01-01"),
            run("watch_start", "id" to "no", "subject" to "x")).forEach { assertFalse(it.getBoolean("ok")) }
        assertTrue(store.all().isEmpty())
        assertEquals(0, planned)
        run("watch_start", "subject" to "x", "until" to LocalDate.now().plusYears(1).toString())
        assertTrue(store.all().single().until > 0)
    }

    @Test fun workWithoutHimStartsNoWatchAndAPageCannotOrderOne() {
        assertFalse(run("watch_start", "subject" to "x", owner = false).getBoolean("ok"))
        assertTrue(store.all().isEmpty())
        assertTrue(ApprovalPolicy.asksFirst("watch_start", true, false))
        assertFalse(ApprovalPolicy.asksFirst("watch_start", false, false))
    }

    @Test fun theReceiptIsProofOnlyOfWhatIsOnThePhone() {
        val made = run("watch_start", "subject" to "gold")
        fun proven(name: String, out: JSONObject) = StepVerifier.verify(name, true, out.toString(), JSONObject()).ok
        assertTrue(proven("watch_start", made))
        assertFalse(proven("watch_stop", made))
        assertFalse(proven("watch_start", run("watch_start")))
    }

    /** Dot M15. */
    @Test fun theListSaysHowManyChangesThereWereAndHowManyAreKept() {
        val id = run("watch_start", "subject" to "gold").getString("id")
        store.update(id) { it.copy(known = WatchState("3"), history = listOf(WatchState("2"), WatchState("3")),
            changes = 7) }
        val row = run("watch_list").getJSONArray("watches").getJSONObject(0)
        assertEquals(listOf(7, 2), listOf(row.getInt("changes_in_all"), row.getInt("states_kept")))
    }
}
