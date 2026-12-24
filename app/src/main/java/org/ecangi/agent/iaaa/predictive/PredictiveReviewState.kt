package org.ecangi.agent.iaaa.predictive

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.modules.ModuleRegistry

/** What the owner has ticked, before it is saved as consent. */
internal data class PredictiveSelection(val promises: Boolean, val radar: Boolean, val daily: Boolean) {
    constructor(consent: PredictiveConsent) : this(consent.promises, consent.radar, consent.daily)
    val anySource: Boolean get() = promises || radar
    fun changed(consent: PredictiveConsent): Boolean = this != PredictiveSelection(consent)
    fun reviewable(consent: PredictiveConsent): Boolean = !changed(consent) && consent.token.isNotBlank() && anySource
}

/** What the open review shows and why. Plain state, so every rule is tested without a screen. */
internal class PredictiveReviewState(private val runtime: PredictiveRuntime, private val registry: ModuleRegistry) {
    var result by mutableStateOf<PredictiveResult?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var evidenceChanged by mutableStateOf(false)
        private set

    /** A result is shown only while the consent and modules that produced it still hold. */
    fun visible(): PredictiveResult? = result?.takeIf { runtime.current(registry, it.lease) }

    /** A new consent or any module change discards the previous projection before reading again. */
    suspend fun reload(consent: PredictiveConsent) {
        if (PredictiveSelection(consent).reviewable(consent)) read(consent.token) else finish(++turn, Answer())
    }

    /** One owner action at a time; a second tap while busy does nothing. */
    fun launch(scope: CoroutineScope, action: suspend PredictiveReviewState.() -> Unit) {
        if (busy) return
        busy = true
        failed = false
        evidenceChanged = false
        scope.launch { take(keep = true) { action(); Answer(result) } }
    }

    suspend fun save(selection: PredictiveSelection) = take {
        Answer(failed = !withContext(Dispatchers.IO) {
            runtime.configure(registry, selection.promises, selection.radar, selection.daily)
        })
    }

    suspend fun read(token: String) = take {
        val read = runtime.scan(registry, token, false)
        Answer(read, failed = read == null)
    }

    suspend fun respond(shown: PredictiveResult, id: String, response: Feedback) = take(keep = true) {
        if (runtime.feedback(registry, shown, id, response)) {
            Answer(runtime.scan(registry, shown.lease.consent.token, false))
        } else Answer(failed = true)
    }

    private data class Answer(val result: PredictiveResult? = null, val failed: Boolean = false,
                              val changed: Boolean = false)

    /** Only the newest work may change what is shown: an older one, even when cancelled late, changes nothing. */
    private var turn = 0

    private suspend fun take(keep: Boolean = false, work: suspend () -> Answer) {
        val mine = ++turn
        busy = true
        failed = false
        evidenceChanged = false
        if (!keep) result = null
        val answer = try { work() }
        catch (cancel: CancellationException) { finish(mine, Answer()); throw cancel }
        catch (_: PredictiveEvidenceChanged) { Answer(changed = true) }
        catch (_: Exception) { Answer(failed = true) }
        finish(mine, answer)
    }

    private fun finish(mine: Int, answer: Answer) {
        if (mine != turn) return
        result = answer.result
        failed = answer.failed
        evidenceChanged = answer.changed
        busy = false
    }
}
