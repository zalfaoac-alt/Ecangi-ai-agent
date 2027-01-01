package org.ecangi.agent.iaaa.promises

/**
 * Reads each conversation until it is understood. One the model cannot answer is tried again twice, then message by
 * message, so at most that single message is given up and counted, and nothing after it ever waits for it.
 */
internal class CommitmentTurns(private val work: CommitmentWork, private val read: suspend (SourceThread) -> Unit) {
    private companion object {
        const val WHOLE_TRIES = 2
        const val UNDERSTOOD = "done"
    }

    /** The conversations that must come back in a later round. */
    suspend fun all(threads: List<SourceThread>): Set<String> {
        val waiting = linkedSetOf<String>()
        var answering = true
        threads.forEach { thread ->
            val outcome = if (answering) one(thread) else CommitmentWork.Outcome.UNAVAILABLE
            if (outcome == CommitmentWork.Outcome.UNAVAILABLE) answering = false
            if (outcome != CommitmentWork.Outcome.DONE) waiting += thread.id
        }
        if (waiting.isEmpty()) work.save { state ->
            state.copy(tries = state.tries - threads.flatMap { listOf(started(it), version(it)) }.toSet())
        }
        return waiting
    }

    private suspend fun one(thread: SourceThread): CommitmentWork.Outcome {
        val tries = work.states.load().tries
        if (tries[version(thread)] == UNDERSTOOD) return CommitmentWork.Outcome.DONE
        val before = tries[started(thread)]?.toIntOrNull() ?: 0
        val outcome = if (before < WHOLE_TRIES) work.attempt { read(thread) } else apart(thread)
        when (outcome) {
            CommitmentWork.Outcome.DONE -> note(version(thread), UNDERSTOOD)
            CommitmentWork.Outcome.SENSELESS -> note(started(thread), (before + 1).toString())
            CommitmentWork.Outcome.UNAVAILABLE -> Unit
        }
        return outcome
    }

    private suspend fun apart(thread: SourceThread): CommitmentWork.Outcome {
        val outcomes = thread.texts.map { text -> work.attempt { read(thread.copy(texts = listOf(text))) } }
        if (CommitmentWork.Outcome.UNAVAILABLE in outcomes) return CommitmentWork.Outcome.UNAVAILABLE
        val lost = outcomes.count { it == CommitmentWork.Outcome.SENSELESS }
        if (lost > 0) work.save { it.copy(health = it.health.copy(skipped = it.health.skipped + lost)) }
        return CommitmentWork.Outcome.DONE
    }

    private fun note(key: String, value: String) {
        work.save { it.copy(tries = it.tries - key + (key to value)) }
    }

    private fun started(thread: SourceThread) = 
        CommitmentReader.digest(thread.id + "/" + thread.texts.firstOrNull()?.id)
    private fun version(thread: SourceThread) =
        CommitmentReader.digest(thread.id + "/" + thread.texts.joinToString(",") { it.id })
}
