package org.ecangi.agent.voice.live

/** Builds the approval notification text. The full request is shown, capped so a notification never overflows. */
internal object LiveApprovalText {
    const val MAX_BODY_CHARS = 600

    fun title(request: LiveApprovalQueue.Request): String = "طلب موافقة: ${request.title}".take(120)

    fun body(request: LiveApprovalQueue.Request): String {
        val text = request.message.trim()
        return if (text.length <= MAX_BODY_CHARS) text else text.take(MAX_BODY_CHARS - 1) + "…"
    }
}
