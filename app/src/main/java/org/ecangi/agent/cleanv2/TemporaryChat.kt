package org.ecangi.agent.cleanv2

/**
 * A temporary chat (like ChatGPT's): nothing is saved to the history and nothing goes into deep memory.
 * Carried by the request's coroutine so the memory step after an answer can see it.
 */
object TemporaryChat : kotlin.coroutines.AbstractCoroutineContextElement(TemporaryChat.Key) {
    object Key : kotlin.coroutines.CoroutineContext.Key<TemporaryChat>

    /** Pure: does this chat go into the saved history? A temporary chat never does. */
    fun saved(sessionId: String, temporaryId: String?): Boolean = sessionId != temporaryId

    const val BANNER = "🕶 محادثة مؤقتة: لا تُحفظ ولا تدخل الذاكرة / Temporary chat: not saved, not remembered"
}
