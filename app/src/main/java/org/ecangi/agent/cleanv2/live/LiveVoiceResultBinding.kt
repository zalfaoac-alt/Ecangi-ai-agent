package org.ecangi.agent.cleanv2.live

/** Foreground UI binding for local read-aloud only. This never authorizes or runs an operation. */
internal class LiveVoiceResultBinding {
    class Ticket internal constructor(internal val session: String)

    private data class Preview(val session: String, val ownerWords: String)
    private var preview: Preview? = null
    private var active: Ticket? = null

    fun preview(session: String, ownerWords: String) {
        invalidate()
        if (session.isNotBlank() && ownerWords.isNotBlank()) preview = Preview(session, ownerWords)
    }

    fun begin(session: String, submitted: String, attached: Boolean, retry: Boolean): Ticket? {
        val draft = preview
        invalidate()
        if (draft == null || attached || retry || draft.session != session || draft.ownerWords != submitted) return null
        return Ticket(session).also { active = it }
    }

    fun take(ticket: Ticket, session: String, foreground: Boolean, stopped: Boolean): Boolean {
        if (active !== ticket) return false
        active = null
        return ticket.session == session && foreground && !stopped
    }

    fun invalidate() {
        preview = null
        active = null
    }
}
