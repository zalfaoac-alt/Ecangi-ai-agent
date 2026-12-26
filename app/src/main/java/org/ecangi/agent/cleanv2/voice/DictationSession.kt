package org.ecangi.agent.cleanv2.voice

/** What the phone's recognizer tells while it listens. */
internal sealed interface Heard {
    data object Ready : Heard
    data object Speaking : Heard
    data class Level(val db: Float) : Heard
    /** [confidence] is null when the recognizer does not say how sure it is. */
    data class Words(val text: String, val final: Boolean, val confidence: Float? = null) : Heard
    data class Failed(val code: Int) : Heard
}

internal interface Recognizer {
    fun listen(attempt: Attempt, tell: (Heard) -> Unit)
    /** Closes the microphone; the last words may still come. */
    fun finish()
    /** Closes everything at once. */
    fun close()
}

/** What the microphone is doing now (VOI-12, VOI-13). */
internal enum class MicPhase { OFF, OPENING, LISTENING, HEARING, WRITING }

/** Time and later work, so tests need no phone and no waiting. */
internal class VoiceClock(val now: () -> Long, val later: (Long, () -> Unit) -> Unit)

/** Where a dictation shows what happens. */
internal interface DictationOut {
    fun phase(phase: MicPhase)
    fun level(db: Float)
    fun words(text: String, final: Boolean)
    /** The next words belong to a new sentence; what was written so far stays. */
    fun newSentence()
    /** The microphone is closed; [problem] is what the owner should know, or null. */
    fun ended(problem: VoiceText.Key?)
    /** This way gave words; the next dictation starts with it. */
    fun worked(attempt: Attempt) = Unit
}

/**
 * One dictation, from his tap until he stops it. The phone's recognizer ends after every sentence and after a few
 * seconds of silence; this keeps listening through pauses, so a pause never cuts him off (VOI-07). It ends when he
 * taps, after a long silence, or at the time limit, so a forgotten microphone closes by itself (VOI-06, VOI-18).
 * Main thread only. Answers from an earlier round, or after the end, are ignored.
 */
internal class DictationSession(
    private val attempts: List<Attempt>, private val open: (Attempt) -> Recognizer,
    private val clock: VoiceClock, private val out: DictationOut
) {
    private var recognizer: Recognizer? = null
    private var phase = MicPhase.OFF
        set(next) {
            if (next == field) return
            field = next
            out.phase(next)
        }
    private var round = 0
    private var way = 0
    private var failures = 0
    private var roundStart = 0L
    private var lastWords = 0L
    private var answered = false
    private var heardAny = false
    private var unclear = false
    private var meter = SoundMeter()

    val active: Boolean get() = phase != MicPhase.OFF

    fun start() {
        if (active) return
        lastWords = clock.now()
        phase = MicPhase.OPENING
        clock.later(LONGEST_MS) { stop() }
        listen()
    }

    /** His tap: the microphone closes now, and the words already said are still written. */
    fun stop() {
        if (!active || phase == MicPhase.WRITING) return
        if (phase == MicPhase.OPENING) { end(null); return }
        phase = MicPhase.WRITING
        recognizer?.finish()
        val mine = round
        clock.later(LAST_WORDS_MS) { if (mine == round) end(null) }
    }

    /** Leaving the screen, a sent message, Stop: closed at once, nothing more is written. */
    fun cancel() { unclear = false; end(null) }

    private fun listen() {
        val mine = ++round
        roundStart = clock.now()
        answered = false
        out.newSentence()
        val attempt = attempts[way]
        val now = recognizer ?: open(attempt).also { recognizer = it }
        now.listen(attempt) { heard -> if (active && mine == round) on(heard) }
        // A recognizer that never answers would leave a dead microphone button on the screen.
        clock.later(NO_ANSWER_MS) { if (active && mine == round && !answered) again(null) }
    }

    private fun on(heard: Heard) {
        answered = true
        when (heard) {
            Heard.Ready -> if (phase == MicPhase.OPENING) phase = MicPhase.LISTENING
            Heard.Speaking -> if (phase != MicPhase.WRITING) phase = MicPhase.HEARING
            is Heard.Level -> { meter.add(heard.db); out.level(heard.db) }
            is Heard.Words -> words(heard)
            is Heard.Failed -> failed(heard.code)
        }
    }

    private fun words(heard: Heard.Words) {
        if (heard.text.isNotBlank()) {
            lastWords = clock.now(); heardAny = true; failures = 0
            if (heard.confidence != null && heard.confidence < SURE) unclear = true
            out.worked(attempts[way])
            if (phase != MicPhase.WRITING) phase = MicPhase.HEARING
            out.words(heard.text, heard.final)
        }
        when {
            !heard.final -> Unit
            phase == MicPhase.WRITING -> end(null)
            heard.text.isBlank() -> quiet()
            else -> { phase = MicPhase.LISTENING; listen() }
        }
    }

    private fun failed(code: Int) {
        if (phase == MicPhase.WRITING) { end(null); return }
        when (DictationPlan.trouble(code)) {
            DictationPlan.Trouble.QUIET -> quiet()
            DictationPlan.Trouble.PERMISSION -> end(VoiceText.Key.NO_PERMISSION)
            DictationPlan.Trouble.LANGUAGE ->
                if (way < attempts.lastIndex) again(code, wait = 0) else end(VoiceText.Key.NO_LANGUAGE)
            DictationPlan.Trouble.CONNECTION, DictationPlan.Trouble.PASSING -> again(code)
        }
    }

    /** A pause. Silence that comes back at once is not a pause but a recognizer that did not listen. */
    private fun quiet() {
        val now = clock.now()
        when {
            now - roundStart < REAL_ROUND_MS -> again(null)
            now - lastWords >= SILENCE_MS -> end(if (heardAny) null else meter.verdict())
            else -> { failures = 0; phase = MicPhase.LISTENING; listen() }
        }
    }

    /** A new recognizer, and the next way if there is one; after [TRIES] failures in a row it says why it stops. */
    private fun again(code: Int?, wait: Long = RETRY_MS) {
        if (wait > 0 && ++failures > TRIES) {
            end(code?.let(VoiceInput::errorKey) ?: VoiceText.Key.TRY_AGAIN)
            return
        }
        recognizer?.close(); recognizer = null
        if (way < attempts.lastIndex) way++
        if (phase != MicPhase.OPENING) phase = MicPhase.LISTENING
        val mine = ++round
        clock.later(wait) { if (active && mine == round && phase != MicPhase.WRITING) listen() }
    }

    private fun end(problem: VoiceText.Key?) {
        if (!active) return
        round++
        recognizer?.close(); recognizer = null
        phase = MicPhase.OFF
        out.ended(problem ?: VoiceText.Key.UNCLEAR.takeIf { unclear })
    }

    companion object {
        /** Silence after which the microphone closes by itself. */
        const val SILENCE_MS = 60_000L
        /** No dictation is longer than this, whatever is heard. */
        const val LONGEST_MS = 10 * 60_000L
        const val NO_ANSWER_MS = 8_000L
        const val LAST_WORDS_MS = 1_500L
        const val RETRY_MS = 400L
        const val REAL_ROUND_MS = 700L
        const val TRIES = 4
        const val SURE = 0.45f
    }
}
