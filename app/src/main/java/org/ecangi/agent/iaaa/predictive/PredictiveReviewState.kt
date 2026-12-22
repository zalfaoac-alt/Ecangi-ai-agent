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
        result = null
        failed = false
        evidenceChanged = false
        if (PredictiveSelection(consent).reviewable(consent)) {
            busy = true
            guarded { read(consent.token) }
        }
    }

    /** One owner action at a time; a second tap while busy does nothing. */
    fun launch(scope: CoroutineScope, action: suspend PredictiveReviewState.() -> Unit) {
        if (busy) return
        busy = true
        failed = false
        evidenceChanged = false
        scope.launch { guarded { action() } }
    }

    suspend fun save(selection: PredictiveSelection) {
        result = null
        failed = !withContext(Dispatchers.IO) {
            runtime.configure(registry, selection.promises, selection.radar, selection.daily)
        }
    }

    suspend fun read(token: String) {
        result = null
        result = runtime.scan(registry, token, false)
        failed = result == null
    }

    suspend fun respond(shown: PredictiveResult, id: String, response: Feedback) {
        if (runtime.feedback(registry, shown, id, response)) {
            result = runtime.scan(registry, shown.lease.consent.token, false)
        } else {
            failed = true
            result = null
        }
    }

    private suspend fun guarded(action: suspend () -> Unit) {
        try { action() }
        catch (cancel: CancellationException) { result = null; throw cancel }
        catch (_: PredictiveEvidenceChanged) { result = null; evidenceChanged = true }
        catch (_: Exception) { result = null; failed = true }
        finally { busy = false }
    }
}
