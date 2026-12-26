package org.ecangi.agent.cleanv2.voice

/** Pure: what the loudness of the microphone says when no words came (VOI-12, VOI-16). */
internal class SoundMeter {
    private var count = 0
    private var sum = 0.0
    private var low = Float.MAX_VALUE
    private var high = -Float.MAX_VALUE

    fun add(db: Float) {
        count++; sum += db
        low = minOf(low, db); high = maxOf(high, db)
    }

    /** Nothing was understood: a dead microphone, a loud place, or simply nobody spoke. */
    fun verdict(): VoiceText.Key = when {
        count < ENOUGH -> VoiceText.Key.NOTHING_HEARD
        high - low < FLAT -> VoiceText.Key.NO_SOUND
        sum / count > LOUD -> VoiceText.Key.NOISY
        else -> VoiceText.Key.NOTHING_HEARD
    }

    companion object {
        private const val ENOUGH = 20
        private const val FLAT = 0.2f
        private const val LOUD = 6.0
        private const val QUIET_DB = -2f
        private const val FULL_DB = 10f

        /** The recognizer's loudness as 0..1 for the bar on the screen. */
        fun bar(db: Float): Float = ((db - QUIET_DB) / (FULL_DB - QUIET_DB)).coerceIn(0f, 1f)
    }
}
