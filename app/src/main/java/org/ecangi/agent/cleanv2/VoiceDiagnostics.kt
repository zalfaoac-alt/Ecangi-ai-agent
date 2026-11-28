package org.ecangi.agent.cleanv2

import android.content.Context
import org.ecangi.agent.iaaa.diag.Diagnostics
import org.ecangi.agent.iaaa.diag.Incident
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Sends fixed observations to the encrypted Phase 5A store off the audio and UI threads. */
internal object VoiceDiagnostics {
    enum class Event(val severity: Incident.Severity, val observed: String) {
        MICROPHONE(Incident.Severity.P2, "Microphone permission, setup or PCM read failed"),
        SESSION_CONFLICT(Incident.Severity.P2, "A second microphone owner was refused"),
        CANCELLATION(Incident.Severity.P1, "A voice job completed normally after cancellation was requested"),
        LATE_REPLY(Incident.Severity.P2, "A completed model reply arrived after its turn ended"),
        LATE_PLAYBACK(Incident.Severity.P2, "Playback reported a start for an inactive turn"),
        PREFIX_UNPROVEN(Incident.Severity.P2, "The captured interruption could not be handed off intact"),
        STT(Incident.Severity.P2, "Speech recognition failed"),
        TTS(Incident.Severity.P2, "Speech playback failed"),
        TTS_RETRY(Incident.Severity.P4, "An inaudible speech segment needed a synthesis retry"),
        RETRIES(Incident.Severity.P3, "Speech recognition exceeded two attempts for a transient failure"),
        APPROVAL_PROOF(Incident.Severity.P1, "A successful tool record lacked the required voice-turn approval proof"),
        SPEECH_MISMATCH(Incident.Severity.P2, "Known unverified content or a conflicting outcome was withheld from speech")
    }

    private val writer = ThreadPoolExecutor(1, 1, 10, TimeUnit.SECONDS, ArrayBlockingQueue(32),
        { task -> Thread(task, "eagle-voice-diagnostics").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardOldestPolicy()).apply { allowCoreThreadTimeOut(true) }

    fun incident(event: Event, code: Int? = null): Incident {
        val rule = "voice-" + event.name.lowercase(java.util.Locale.ROOT).replace('_', '-')
        val evidence = code?.takeIf { it in -200..99 }?.let { listOf("code=$it") }.orEmpty()
        return Incident(Incident.fingerprint("voice", rule, code = evidence.joinToString()), "voice", rule,
            event.severity, event.observed, "Voice session, evidence and approval checks pass", event.observed,
            evidence, if (event == Event.PREFIX_UNPROVEN || event == Event.APPROVAL_PROOF)
                Incident.Cause.INSUFFICIENT_EVIDENCE else Incident.Cause.CONFIRMED)
    }

    fun report(context: Context, event: Event, code: Int? = null) {
        val app = context.applicationContext
        writer.execute { runCatching { Diagnostics.store(app).record(incident(event, code), Diagnostics.build) } }
    }
}
