package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.CancellationException
import java.io.IOException

/** The one way a round reads the model or writes anything: each step first checks that it may still go on. */
internal class CommitmentWork(
    val register: PromiseStore,
    val states: CommitmentStateStore,
    val ports: CommitmentPorts,
    private val permit: PromisePublication.Permit,
    private val active: () -> Boolean
) {
    /** The model gave no answer (key, network, budget): the round goes on without it and tries again later. */
    private class ModelUnavailable(cause: Exception) : Exception(cause)

    private var questions = 0

    fun requireActive() {
        if (!active()) throw CancellationException("Commitment engine stopped")
    }

    fun save(edit: (CommitmentState) -> CommitmentState): CommitmentState {
        requireActive()
        return states.change(edit)
    }

    fun write(change: (List<PromiseRecord>) -> List<PromiseRecord>): List<PromiseRecord> {
        requireActive()
        return register.update(permit, change)
    }

    suspend fun ask(prompt: String): String {
        requireActive()
        val answer = try {
            check(questions++ < MAX_QUESTIONS) { "round limit" }
            ports.model(prompt)
        } catch (stop: CancellationException) {
            throw stop
        } catch (error: IllegalStateException) {
            unavailable(error)
        } catch (error: IOException) {
            unavailable(error)
        }
        requireActive()
        return answer
    }

    private fun unavailable(error: Exception): Nothing = throw ModelUnavailable(error)

    /** A step that needs the model may be missed without losing the round; what it left undone is tried again. */
    suspend fun optional(step: suspend () -> Unit): Boolean = try {
        step()
        true
    } catch (_: ModelUnavailable) {
        false
    } catch (_: IllegalArgumentException) {
        false
    }

    companion object {
        const val MAX_QUESTIONS = 40
    }
}
