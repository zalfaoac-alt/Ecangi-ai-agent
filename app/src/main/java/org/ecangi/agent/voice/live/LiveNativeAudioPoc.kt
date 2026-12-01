package org.ecangi.agent.voice.live

import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.FunctionResponsePart
import com.google.firebase.ai.type.LiveAudioConversationConfig
import com.google.firebase.ai.type.LiveSession
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.Transcription
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * EXPERIMENT ONLY, branch phase8/firebase-native-audio-poc. Never merged.
 *
 * Runs the SDK's own audio loop with interruptions enabled, to measure on the device whether barge-in
 * stops playback and whether echo cancellation stops Eagle from interrupting itself. It performs NO
 * actions: every tool call is refused. The SDK's audio loop consumes the receive stream and exposes no
 * turn-complete hook, so the voice authority (LiveVoiceAuthority.nextTurn) cannot be enforced here.
 */
@OptIn(PublicPreviewAPI::class)
internal object LiveNativeAudioPoc {
    const val ENABLED = true

    fun refuse(call: FunctionCallPart): FunctionResponsePart = FunctionResponsePart(
        call.name,
        JsonObject(mapOf("status" to JsonPrimitive("POC_NO_ACTIONS"), "answer" to JsonPrimitive(""))),
        call.id
    )

    suspend fun run(session: LiveSession, transcript: (Transcription?, Transcription?) -> Unit, active: () -> Boolean) {
        val config = LiveAudioConversationConfig.Builder()
            .setFunctionCallHandler { refuse(it) }
            .setTranscriptHandler { incoming, outgoing ->
                android.util.Log.i("EaglePoc", "TRANSCRIPT_EVENT user=${incoming != null} model=${outgoing != null}")
                transcript(incoming, outgoing)
            }
            .setGoAwayHandler { android.util.Log.i("EaglePoc", "GO_AWAY") }
            .setEnableInterruptions(true)
            .build()
        session.startAudioConversation(config)
        android.util.Log.i("EaglePoc", "CONVERSATION_STARTED")
        try {
            while (active() && session.isAudioConversationActive()) delay(500)
        } finally {
            session.stopAudioConversation()
            android.util.Log.i("EaglePoc", "CONVERSATION_STOPPED")
        }
    }
}
