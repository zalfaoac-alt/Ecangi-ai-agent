package org.ecangi.agent

/** Only read-only model inference is retried; tool calls and external actions are not. */
internal object DeepSeekResponsePolicy {
    fun retryBlankOnce(request: () -> String): String {
        val first = request()
        if (first.isNotBlank()) return first
        val second = request()
        if (second.isNotBlank()) return second
        throw DeepSeekEmptyContentException()
    }
}

internal class DeepSeekEmptyContentException :
    IllegalStateException("DeepSeek returned empty content after one retry; please try again later")
