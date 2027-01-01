package org.ecangi.agent.iaaa.promises

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** A phone in memory: its sources, clock, model and notifications. The register and state files are the real ones. */
internal class FakeCommitmentPorts(private val dir: File) : CommitmentPorts {
    val home: File get() = dir
    var clock = CommitmentFixtures.NOW
    var online = true
    var mailbox: List<SourceThread> = emptyList()
    var mailRows: List<PromiseRecord> = emptyList()
    var notes: List<SourceThread> = emptyList()
    var documents: List<SourceThread> = emptyList()
    var slots: List<CalendarSlot>? = emptyList()
    var accepted = true
    var beforeAnswer: () -> Unit = {}
    var discovery: (String) -> JSONArray = { JSONArray() }
    var changes: (String) -> JSONArray = { JSONArray() }
    val questions = mutableListOf<String>()
    val alerts = mutableListOf<List<CommitmentNotices.Notice>>()
    val clashes = mutableListOf<CommitmentConflicts.Conflict>()
    val briefings = mutableListOf<CommitmentBriefing>()
    val register = PromiseStore(dir)
    val states = CommitmentStateStore(dir)
    var alive = true
    /** Each time the engine asks whether it may go on, counted from its last look at the calendar; not before it. */
    var whenChecked: (Int) -> Unit = {}
    private var checks: Int? = null
    private fun mayGoOn(): Boolean {
        checks = checks?.plus(1)?.also(whenChecked)
        return alive
    }
    private val always = PromisePublication.Permit { checkpoint, replace -> checkpoint(); replace() }

    /** A new engine each time, as after a restart: nothing survives but the files. */
    fun engine() = CommitmentEngine(work())
    fun work() = CommitmentWork(PromiseStore(dir), CommitmentStateStore(dir), this, always, ::mayGoOn)

    private fun report(found: Int) =
        SourceReport(if (online) SourceOutcome.OK else SourceOutcome.UNAVAILABLE, clock, found)

    override suspend fun mail(state: CommitmentState, granted: () -> Boolean): CommitmentPorts.Mail {
        if (!online) return CommitmentPorts.Mail(emptyList(), report(0), state)
        register.merge(mailRows)
        val fresh = mailbox.filter { state.threads[it.id] != it.texts.last().id }
        return CommitmentPorts.Mail(fresh, report(fresh.size),
            state.copy(threads = state.threads + fresh.associate { it.id to it.texts.last().id }))
    }

    override suspend fun chats(state: CommitmentState): CommitmentPorts.Texts {
        val fresh = if (online) notes.filter { it.texts.last().at > state.chatsTo } else emptyList()
        val reached = fresh.maxOfOrNull { it.texts.last().at } ?: state.chatsTo
        return CommitmentPorts.Texts(fresh, report(fresh.size), state.copy(chatsTo = reached))
    }

    override suspend fun files(state: CommitmentState, granted: () -> Boolean): CommitmentPorts.Texts {
        val fresh = if (online) documents.filter { it.id !in state.files } else emptyList()
        return CommitmentPorts.Texts(fresh, report(fresh.size),
            state.copy(files = state.files + fresh.associate { it.id to "1" }))
    }

    override suspend fun calendar(): List<CalendarSlot>? = slots.also { checks = 0 }
    override suspend fun lessons(ownWords: Boolean): String =
        "- he calls Dana the supplier" + if (ownWords) "" else "\n- Commitments: like \"$LESSON\" is none"
    /** His budget is reached and a free service goes on with his own words. */
    var free = false
    override val ownWordsOnly: Boolean get() = free
    /** What a free service could have seen. */
    val seenFree = mutableListOf<String>()
    override fun now(): Long = clock

    override suspend fun model(prompt: String, ownWords: Boolean): String {
        if (!online) throw IOException("offline")
        if (ownWords) seenFree += prompt else if (free) throw IOException("budget")
        questions += prompt
        beforeAnswer()
        val data = prompt.substringAfter("(JSON):\n", "[]").substringBefore("\nOPEN COMMITMENTS")
        return when {
            "\"commitments\"" in prompt -> JSONObject().put("commitments", discovery(prompt)).toString()
            "\"changes\"" in prompt -> JSONObject().put("changes", changes(prompt)).toString()
            "\"details\"" in prompt -> JSONObject().put("details", JSONArray().apply {
                val asked = JSONArray(data)
                repeat(asked.length()) { put(JSONObject().put("id", asked.getJSONObject(it).getString("id"))) }
            }).toString()
            else -> "Hello Dana, is there any news?"
        }
    }

    override fun alert(
        notices: List<CommitmentNotices.Notice>, conflicts: List<CommitmentConflicts.Conflict>
    ): Boolean {
        if (accepted) { alerts += notices; clashes += conflicts }
        return accepted
    }

    val troubles = mutableListOf<Set<CommitmentHealth.Problem>>()
    override fun trouble(problems: Set<CommitmentHealth.Problem>): Boolean {
        if (accepted) troubles += problems
        return accepted
    }

    override fun briefing(value: CommitmentBriefing): Boolean {
        if (accepted) briefings += value
        return accepted
    }

    companion object {
        /** A sentence of a mail he once corrected: it lives in the learning store. */
        const val LESSON = "We will pay the invoice"
    }
}
