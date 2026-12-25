package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.deepmemory.EvidenceOrder
import org.ecangi.agent.iaaa.deepmemory.SecureJson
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

    /** The register as it is now; what is said from it later is checked against this. */
    fun seen(): Long = PromiseStore.revision.get()

    /**
     * Shows him something that still holds: Stop, the module switch, a restore and every change of the register are
     * held back while it is shown. Null, and nothing is shown, when the register changed since [seen].
     */
    fun announce(seen: Long, show: () -> Boolean): Boolean? {
        var shown: Boolean? = null
        permit.publish(::requireActive) {
            EvidenceOrder.publish({ seen() == seen }) { shown = show() }
        }
        return shown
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

    /** What became of one reading: done, no answer at all, or an answer (or refusal) that makes no sense for it. */
    enum class Outcome { DONE, UNAVAILABLE, SENSELESS }

    suspend fun attempt(step: suspend () -> Unit): Outcome = try {
        step()
        Outcome.DONE
    } catch (_: ModelUnavailable) {
        Outcome.UNAVAILABLE
    } catch (_: IllegalArgumentException) {
        Outcome.SENSELESS
    }

    /** One part of a round. Its failure is reported and never stops the parts after it; Stop always does. */
    suspend fun part(step: suspend () -> Unit): Boolean = try {
        step()
        true
    } catch (stop: CancellationException) {
        throw stop
    } catch (_: IllegalStateException) {
        false
    } catch (_: IllegalArgumentException) {
        false
    } catch (_: IOException) {
        false
    } catch (_: SecurityException) {
        false
    } catch (_: SecureJson.Damaged) {
        false
    }

    /** A step that needs the model may be missed without losing the round; what it left undone is tried again. */
    suspend fun optional(step: suspend () -> Unit): Boolean = attempt(step) == Outcome.DONE

    companion object {
        const val MAX_QUESTIONS = 40
    }
}
