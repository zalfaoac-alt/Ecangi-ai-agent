package org.ecangi.agent.iaaa

/** Plain-text stages have no tools and must never interpret strings from an explicitly incomplete turn. */
internal fun ModelTurn.completePlainTextOrNull(): String? {
    if (toolCalls.isNotEmpty() || finishReason != null && finishReason != "stop") return null
    return content?.trim()?.takeIf { it.isNotEmpty() }
}
