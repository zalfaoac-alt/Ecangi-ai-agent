package org.ecangi.agent.cleanv2.voice

/** Where a conversation by voice stands. */
internal enum class TalkPhase { OFF, LISTENING, THINKING, SPEAKING, ASKING, PAUSED }

/**
 * The chat he talks in. [send] is false when it cannot take a message now; it says why itself. [stopAnswer] stops the
 * answer being worked on. [keep] gets words of his that were not sent: they go into the message bar, where he can send
 * or change them.
 */
internal class TalkChat(val send: (String) -> Boolean, val stopAnswer: () -> Unit, val keep: (String) -> Unit)

/** What a conversation by voice needs from the phone and from the chat. Each of these may be called at any time. */
internal interface TalkOut {
    fun phase(phase: TalkPhase)
    /** His words as heard so far, for the screen. */
    fun words(text: String)
    /** Opens the microphone; [whileReading] when Eagle's own voice goes on meanwhile. */
    fun listen(whileReading: Boolean)
    fun closeEars()
    val chat: TalkChat
    fun say(text: String)
    fun hush()
    /** May he interrupt with his voice now: with headphones always, with the loudspeaker when he chose it. */
    fun hearsOverVoice(): Boolean
    /** A short sentence for a long wait; [minutes] is 0 the first time. */
    fun stillWorking(minutes: Long): String
}

/**
 * One conversation by voice, from his tap until he ends it: it listens, sends what he said when he falls silent, reads
 * the answer, and listens again. He may interrupt at every moment: a tap always works, his voice where the microphone
 * can hear him over the reading. Main thread only; everything that arrives late from an earlier moment is ignored.
 */
internal class Talk(private val out: TalkOut, private val clock: VoiceClock) {
    var phase = TalkPhase.OFF
        private set(next) { if (field != next) { field = next; out.phase(next) } }
    /** Changes with every new moment, so that a timer of an earlier one does nothing. */
    private var moment = 0
    private var said = ""
    private var part = ""
    private var reading = ""
    /** What was being read when he interrupted: the recognizer repeats it until this sentence of his ends. */
    private var echo = ""
    private var earsOpened = 0L

    val on: Boolean get() = phase != TalkPhase.OFF

    fun start() { if (!on) listen() }

    fun end() {
        if (!on) return
        moment++
        heard().let { if (it.isNotEmpty()) out.chat.keep(it) }
        phase = TalkPhase.OFF
        out.closeEars(); out.hush(); clear()
    }

    /** The one large button: send now, stop and listen, or go on, as the moment asks. */
    fun tap() {
        when (phase) {
            TalkPhase.OFF, TalkPhase.ASKING -> Unit
            TalkPhase.LISTENING -> if (heard().isNotBlank()) send() else pause()
            TalkPhase.THINKING -> { moment++; phase = TalkPhase.LISTENING; out.chat.stopAnswer(); listen() }
            TalkPhase.SPEAKING, TalkPhase.PAUSED -> listen()
        }
    }

    /** Words while he is still in the sentence. */
    fun hears(text: String) {
        if (text.isBlank()) return
        when (phase) {
            TalkPhase.LISTENING -> Echo.own(text, echo).let { if (it.isNotEmpty()) { part = it; moment++; show() } }
            TalkPhase.SPEAKING -> if (Echo.interrupts(text, reading)) interrupted(text)
            else -> Unit
        }
    }

    /** A whole sentence. He may go on after a breath, so it is sent only after [BREATH_MS] of silence. */
    fun sentence(text: String) {
        if (phase == TalkPhase.SPEAKING && Echo.interrupts(text, reading)) interrupted(text)
        if (phase != TalkPhase.LISTENING || text.isBlank()) return
        val whole = Echo.own(text, echo)
        val silenceOnly = echo.isNotEmpty() && said.isEmpty() && SpokenAnswer.asksForSilence(whole)
        echo = ""; part = ""
        if (!silenceOnly) said = (said + " " + whole).trim()
        show()
        val mine = ++moment
        if (said.isNotEmpty()) clock.later(BREATH_MS) { if (mine == moment && phase == TalkPhase.LISTENING) send() }
    }

    /** The microphone closed by itself: a long silence, no connection, a call. */
    fun earsClosed() {
        when (phase) {
            TalkPhase.LISTENING -> if (heard().isNotBlank()) send() else pause()
            // One that closes at once would only open and close for the whole answer; the tap is still there.
            TalkPhase.SPEAKING -> if (clock.now() - earsOpened >= WORTH_MS && out.hearsOverVoice()) openEars(true)
            else -> Unit
        }
    }

    /** He wrote a message with the keyboard meanwhile: its answer is heard like any other. */
    fun working() {
        if (phase != TalkPhase.LISTENING && phase != TalkPhase.PAUSED && phase != TalkPhase.SPEAKING) return
        moment++
        out.closeEars(); out.hush(); clear()
        think()
    }

    /** The answer, or the reason there is none. An answer he interrupted stays in the chat and is not read. */
    fun answered(text: String) {
        if (phase != TalkPhase.THINKING && phase != TalkPhase.ASKING) return
        moment++
        out.hush()
        if (text.isBlank()) { listen(); return }
        reading = text
        phase = TalkPhase.SPEAKING
        out.say(text)
        if (phase == TalkPhase.SPEAKING && out.hearsOverVoice()) openEars(true)
    }

    /** The sentence he is hearing now, with the one before it: the only echo there can be. */
    fun saying(sentences: String) { if (phase == TalkPhase.SPEAKING) reading = sentences }

    /** The reading ended, or the phone could not read: it is his turn. */
    fun readingOver() { if (phase == TalkPhase.SPEAKING) listen() }

    /** An approval card is open: it has the voice until he answers it. */
    fun asking(open: Boolean, working: Boolean) {
        if (!on || open == (phase == TalkPhase.ASKING)) return
        moment++
        if (open) { out.closeEars(); out.hush(); clear(); phase = TalkPhase.ASKING }
        else if (working) think() else listen()
    }

    private fun interrupted(text: String) {
        echo = reading
        moment++
        phase = TalkPhase.LISTENING
        out.hush()
        part = Echo.own(text, echo)
        show()
    }

    private fun listen() {
        val mine = ++moment
        out.closeEars(); out.hush(); clear()
        phase = TalkPhase.LISTENING
        // The last sound of the reading leaves the room first, or it would be written as his words.
        clock.later(ROOM_MS) { if (mine == moment && phase == TalkPhase.LISTENING) openEars(false) }
    }

    private fun openEars(whileReading: Boolean) { earsOpened = clock.now(); out.listen(whileReading) }

    private fun pause() { moment++; out.closeEars(); clear(); phase = TalkPhase.PAUSED }

    private fun send() {
        val text = heard()
        moment++
        out.closeEars(); clear()
        phase = TalkPhase.THINKING
        if (out.chat.send(text)) think() else { out.chat.keep(text); out.words(text); phase = TalkPhase.PAUSED }
    }

    private fun think() {
        phase = TalkPhase.THINKING
        waiting(moment, clock.now(), FIRST_WORD_MS)
    }

    /** A long silence would feel like a broken line: one sentence soon, then one every few minutes. */
    private fun waiting(mine: Int, since: Long, next: Long): Unit = clock.later(next) {
        if (mine == moment && phase == TalkPhase.THINKING) {
            out.say(out.stillWorking((clock.now() - since) / MINUTE_MS))
            waiting(mine, since, EVERY_MS)
        }
    }

    private fun heard() = (said + " " + part).trim()
    private fun show() = out.words(heard())
    private fun clear() { said = ""; part = ""; echo = ""; out.words("") }

    companion object {
        /** With the recognizer's own patience at the end of a sentence this is a little over a breath. */
        const val BREATH_MS = 1_200L
        const val ROOM_MS = 250L
        const val WORTH_MS = 10_000L
        const val FIRST_WORD_MS = 12_000L
        const val MINUTE_MS = 60_000L
        const val EVERY_MS = 5 * MINUTE_MS
    }
}
