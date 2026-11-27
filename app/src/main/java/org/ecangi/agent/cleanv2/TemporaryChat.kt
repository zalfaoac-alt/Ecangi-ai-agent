package org.ecangi.agent.cleanv2

/**
 * A temporary chat (like ChatGPT's): nothing is saved to the history and nothing goes into deep memory.
 * Carried by the request's coroutine so the memory step after an answer can see it.
 */
object TemporaryChat : kotlin.coroutines.AbstractCoroutineContextElement(TemporaryChat.Key) {
    object Key : kotlin.coroutines.CoroutineContext.Key<TemporaryChat>

    /** Pure: does this chat go into the saved history? A temporary chat never does. */
    fun saved(sessionId: String, temporaryId: String?): Boolean = sessionId != temporaryId

    /** Pages read in a temporary chat are kept only in a scratch folder, emptied when the chat is left. */
    fun ledgerRoot(context: android.content.Context, ctx: kotlin.coroutines.CoroutineContext): java.io.File =
        if (ctx[Key] != null) java.io.File(context.cacheDir, "temporary-chat") else context.filesDir

    fun scratch(context: android.content.Context) = java.io.File(context.cacheDir, "temporary-chat")
    fun clear(context: android.content.Context) { runCatching { scratch(context).deleteRecursively() } }

    const val BANNER = "🕶 محادثة مؤقتة: لا تُحفظ ولا تدخل الذاكرة / Temporary chat: not saved, not remembered"
}
