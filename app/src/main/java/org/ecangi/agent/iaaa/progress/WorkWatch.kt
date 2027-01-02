package org.ecangi.agent.iaaa.progress

import org.ecangi.agent.iaaa.progress.WorkLog.Kind
import org.ecangi.agent.iaaa.progress.WorkLog.Wish

/** What a research tells about itself while it runs, and where it asks what he wants changed. */
internal interface WorkWatch {
    fun planned(goal: String) = Unit
    fun looking(goal: String) = Unit
    fun reading(site: String) = Unit
    /** [news]: the model's one line on what this part gave, in his language. */
    fun found(goal: String, news: String, major: Boolean) = Unit
    fun closed(goal: String) = Unit
    fun blocked(what: String) = Unit
    fun changed(words: String) = Unit
    fun writing() = Unit
    /** Every order he has given so far, oldest first. */
    suspend fun orders(): List<WorkLog.Order> = emptyList()

    object Silent : WorkWatch
}

internal class LoggedWatch(
    private val log: WorkLog,
    /** How the orders are read: a run that is repeated after a cut must be told the same as the first time. */
    private val recorded: suspend (read: () -> String) -> String = { it() }
) : WorkWatch {
    override fun planned(goal: String) { log.note(Kind.PLANNED, goal) }
    override fun looking(goal: String) { log.note(Kind.LOOKING, goal) }
    override fun reading(site: String) { log.note(Kind.READING, site) }
    override fun found(goal: String, news: String, major: Boolean) {
        if (news.isNotBlank()) log.note(Kind.FOUND, goal, news, major) }
    override fun closed(goal: String) { log.note(Kind.CLOSED, goal) }
    override fun blocked(what: String) { log.note(Kind.BLOCKED, what) }
    override fun changed(words: String) { log.note(Kind.CHANGED, words) }
    override fun writing() { log.note(Kind.WRITING, "") }
    override suspend fun orders(): List<WorkLog.Order> =
        WorkLog.decode(recorded { WorkLog.encode(WorkLog.State(orders = log.state().orders)) }).orders
}

/** His orders as the research takes them: each change once, and «give me what you have» for good. */
internal class Steering(private val watch: WorkWatch) {
    private var taken = 0
    var finish = false
        private set
    /** All he changed on the way, for the questions that follow and for the report. */
    val changes = mutableListOf<String>()

    /** The new changes since the last look. */
    suspend fun look(): List<String> {
        val orders = watch.orders()
        val fresh = orders.drop(taken)
        taken = orders.size
        if (fresh.any { it.wish == Wish.FINISH }) finish = true
        return fresh.filter { it.wish == Wish.CHANGE && it.words.isNotBlank() }.map { it.words }
            .onEach { changes += it; watch.changed(it) }
    }

    fun request(question: String): String = if (changes.isEmpty()) question else question +
        "\n(While you worked, the owner added or changed this; it comes before the words above: " +
        changes.joinToString("; ") + ")"
}
