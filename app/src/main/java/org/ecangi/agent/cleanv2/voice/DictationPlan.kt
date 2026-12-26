package org.ecangi.agent.cleanv2.voice

/** One way to ask the phone for words: which language tag, and whether the audio may leave the phone. */
internal data class Attempt(val tag: String, val preferOffline: Boolean, val onPhoneOnly: Boolean = false)

/** Pure: in which order the ways are tried, and what each recognizer error means for the dictation (VOI-05, VOI-17). */
internal object DictationPlan {
    enum class Trouble { QUIET, LANGUAGE, CONNECTION, PERMISSION, PASSING }

    /**
     * The phone's own model first, then the same service with its network, then the language without its country.
     * In strict local mode the audio never leaves the phone, so only the on-phone recognizer is asked.
     * [worked] is the way that last gave words; it goes first, so no word is lost to a way known to fail.
     */
    fun attempts(tag: String, strictLocal: Boolean, worked: Attempt? = null): List<Attempt> {
        val tags = listOf(tag, tag.substringBefore('-')).distinct()
        val ways = if (strictLocal) tags.map { Attempt(it, preferOffline = true, onPhoneOnly = true) }
        else listOf(Attempt(tag, preferOffline = true)) + tags.map { Attempt(it, preferOffline = false) }
        return if (worked in ways) listOfNotNull(worked) + (ways - setOfNotNull(worked)) else ways
    }

    fun trouble(code: Int): Trouble = when (code) {
        NO_MATCH, SPEECH_TIMEOUT -> Trouble.QUIET
        LANGUAGE_NOT_SUPPORTED, LANGUAGE_UNAVAILABLE -> Trouble.LANGUAGE
        NETWORK, NETWORK_TIMEOUT, SERVER -> Trouble.CONNECTION
        PERMISSION -> Trouble.PERMISSION
        else -> Trouble.PASSING
    }

    // The values of android.speech.SpeechRecognizer; the later ones do not exist on every Android Eagle runs on.
    private const val NETWORK_TIMEOUT = 1
    private const val NETWORK = 2
    private const val SERVER = 4
    private const val SPEECH_TIMEOUT = 6
    private const val NO_MATCH = 7
    private const val PERMISSION = 9
    const val TOO_MANY_REQUESTS = 10
    const val LANGUAGE_NOT_SUPPORTED = 12
    const val LANGUAGE_UNAVAILABLE = 13
}
