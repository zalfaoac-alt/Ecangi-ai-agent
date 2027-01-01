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
    active: () -> Boolean
) {
    /** The model gave no answer (key, network, budget): the round goes on without it and tries again later. */
    private class ModelUnavailable(cause: Exception) : Exception(cause)

    val gate = CommitmentGate(states, active)
    private var questions = 0

    /**
     * Reads one source under his permission for it. True when it was read, or when he does not or no longer allows
     * it; false when it broke, which is reported.
     */
    suspend fun under(
        source: CommitmentSource, grant: CommitmentGrant? = states.grant(source), step: suspend () -> Unit
    ): Boolean {
        if (grant == null) return true
        gate.reading = grant
        return try {
            gate.requireMay()
            part(step).also { read ->
                if (!read) save { it.report(source, SourceOutcome.FAILED, ports.now()) }
            }
        } catch (_: CommitmentGate.Withdrawn) {
            true
        } finally {
            gate.reading = null
        }
    }

    fun save(edit: (CommitmentState) -> CommitmentState): CommitmentState {
        gate.requireMay()
        return states.change {
            gate.requireGranted()
            edit(it)
        }
    }

    /** His settings are changed under the same lock as a publication, so the permission holds as it is published. */
    fun write(change: (List<PromiseRecord>) -> List<PromiseRecord>): List<PromiseRecord> {
        gate.requireMay()
        return register.update({ checkpoint, replace ->
            permit.publish({
                gate.requireGranted()
                checkpoint()
            }, replace)
        }, change)
    }

    /** The register as it is now; what is said from it later is checked against this. */
    fun seen(): Long = PromiseStore.revision.get()

    /**
     * Shows him something that still holds: Stop, the module switch, a restore and every change of the register are
     * held back while it is shown. Null, and nothing is shown, when the register changed since [seen] or when the
     * permission [used] for it no longer stands.
     */
    fun announce(seen: Long, used: CommitmentGrant? = null, show: () -> Boolean): Boolean? {
        var shown: Boolean? = null
        permit.publish(gate::requireActive) {
            EvidenceOrder.publish({ seen() == seen && used?.holds != false }) { shown = show() }
        }
        return shown
    }

    /**
     * One step that asks the model. [step] is told whether to put his own words only in the question; then, and only
     * then, a free service may answer it. [possible] is false for what is never in his own words.
     */
    suspend fun <T> inOwnWords(possible: Boolean = true, step: suspend (Boolean) -> T): T {
        val own = possible && ports.ownWordsOnly
        return try {
            step(own)
        } catch (failed: ModelUnavailable) {
            // The budget ended with this very question: it is asked again without what may not move.
            if (own || !possible || !ports.ownWordsOnly) throw failed
            step(true)
        }
    }

    suspend fun ask(prompt: String, ownWords: Boolean = false): String {
        gate.requireMay()
        val answer = try {
            check(questions++ < MAX_QUESTIONS) { "round limit" }
            ports.model(prompt, ownWords)
        } catch (stop: CancellationException) {
            throw stop
        } catch (error: IllegalStateException) {
            unavailable(error)
        } catch (error: IOException) {
            unavailable(error)
        }
        gate.requireMay()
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

    companion object {
        const val MAX_QUESTIONS = 40
    }
}
