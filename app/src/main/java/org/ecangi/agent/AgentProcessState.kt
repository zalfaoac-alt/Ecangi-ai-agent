package org.ecangi.agent

import android.content.Context
import java.util.concurrent.atomic.AtomicBoolean

/** One storage coordinator per app process; Activity recreation must not requeue live work. */
object AgentProcessState {
    private val recovered = AtomicBoolean(false)
    @Volatile private var engine: PersistentTaskEngine? = null
    @Volatile private var conversations: ConversationStore? = null

    @Synchronized fun tasks(context: Context): PersistentTaskEngine =
        engine ?: PersistentTaskEngine(context.applicationContext).also { engine = it }

    @Synchronized fun chats(context: Context): ConversationStore =
        conversations ?: ConversationStore(context.applicationContext).also { conversations = it }

    fun recoverOnce(engine: PersistentTaskEngine) {
        if (recovered.compareAndSet(false, true)) {
            try { engine.recoverInterrupted() }
            catch (error: Exception) { recovered.set(false); throw error }
        }
    }
}
