package org.ecangi.agent.iaaa.cite

import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * C5 final closure (C): the single owner of a chat turn's semantic verdicts, from assessment to final reply assembly.
 *
 * The caller wraps the whole turn (ChatTurn.run and then ChatTurn.reply) in [owned]. The turn id is immutable and
 * carried both explicitly (AgentAnswer.turn, reply) and as a coroutine context element (SemanticSupport.TURN, per the
 * kotlinx.coroutines asContextElement contract), so verdicts stay readable through run, review, revision and reply.
 * The non-suspending `finally` (kotlinx.coroutines cancellation docs: finally runs on cancellation; NonCancellable is
 * needed only for suspending cleanup) ends the turn when it completes, fails or is cancelled at any point, including
 * between run and reply; nothing is dropped before the reply is assembled. Ordinary, temporary and concurrent turns
 * each get their own id.
 */
object AssessmentTurns {
    fun newId(): String = UUID.randomUUID().toString()

    suspend fun <T> owned(block: suspend (turn: String) -> T): T {
        val turn = newId()
        try {
            return withContext(SemanticSupport.turnElement(turn)) { block(turn) }
        } finally {
            SemanticSupport.forget(turn)
        }
    }
}
