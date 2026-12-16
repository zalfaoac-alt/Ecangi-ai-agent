package org.ecangi.agent.cleanv2.live

internal enum class LiveVoice { Sulafat, Algieba }
internal enum class LiveEngine(val id: String) {
    PRIMARY("gemini-4-live"), SECONDARY("gemini-3.8-live"), ANDROID_TTS("android-tts");
    fun next(error: LiveError): LiveEngine? = when {
        this == ANDROID_TTS || error == LiveError.IDLE || error == LiveError.STOPPED -> null
        this == PRIMARY && error in setOf(LiveError.MODEL, LiveError.NETWORK, LiveError.PROVIDER) -> SECONDARY
        else -> ANDROID_TTS
    }
}
internal enum class LiveError { AUTH, MODEL, NETWORK, CONFIG, QUOTA, PROVIDER, MEDIA, IDLE, STOPPED, OWNER_WORDS_UNAVAILABLE }
internal object LiveVoicePolicy {
    const val INPUT_HZ = 16_000
    const val OUTPUT_HZ = 24_000
    const val CHANNELS = 1
    const val SAMPLE_BITS = 16
    // UNVERIFIED LIVE: 120 seconds from setup or last real input/active output.
    // Ping/pong and resumption metadata do not count; never send synthetic keepalive audio.
    const val IDLE_MS = 120_000L
    fun idle(now: Long, last: Long) = now - last >= IDLE_MS

    fun status(code: Int, providerReason: String = ""): LiveError = when {
        code in setOf(401, 403) -> LiveError.AUTH
        code == 404 -> LiveError.MODEL
        code == 429 && providerReason == "MODEL_QUOTA_EXHAUSTED" -> LiveError.MODEL
        code == 429 -> LiveError.QUOTA
        code in 400..499 -> LiveError.CONFIG
        else -> LiveError.PROVIDER
    }
}
