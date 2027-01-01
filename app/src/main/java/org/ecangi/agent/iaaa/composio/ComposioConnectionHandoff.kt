package org.ecangi.agent.iaaa.composio

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.ecangi.agent.iaaa.live.LiveExecutionJournal

/** In-memory OAuth UI handoff. A credential write or module stop invalidates even a request still in flight. */
internal class ComposioConnectionHandoff(private val now: () -> Long = System::nanoTime) {
    class Connection(val toolkit: String, internal val url: String, internal val deadline: Long,
                     private val origin: LiveExecutionJournal?) {
        fun belongsTo(turn: LiveExecutionJournal?): Boolean = origin != null && origin === turn
    }

    private val pending = MutableStateFlow<Connection?>(null)
    val connection = pending.asStateFlow()
    private var generation = 0L

    @Synchronized fun revision() = generation
    @Synchronized fun isCurrent(revision: Long) = revision == generation

    @Synchronized fun invalidate() {
        generation++
        pending.value = null
    }

    @Synchronized fun clearFor(toolkit: String) {
        if (pending.value?.toolkit == toolkit) pending.value = null
    }

    @Synchronized fun offer(revision: Long, toolkit: String, url: String, origin: LiveExecutionJournal?): Boolean {
        if (revision != generation) return false
        pending.value = Connection(toolkit, url, now() + TimeUnit.MINUTES.toNanos(5), origin)
        return true
    }

    @Synchronized fun take(expected: Connection): String? {
        if (pending.value !== expected) return null
        pending.value = null
        return expected.url.takeIf { expected.deadline - now() > 0L }
    }
}
