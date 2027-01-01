package org.ecangi.agent.iaaa.composio

import org.json.JSONArray
import org.json.JSONObject

/** What the direct route needs from a mailbox. Messages come back in the shape the Gmail readers already accept. */
internal interface DirectMailbox {
    class Page(val messages: JSONArray, val next: String?)
    class File(val name: String, val mime: String, val bytes: ByteArray)
    class People(val to: List<String>, val cc: List<String>, val bcc: List<String>)
    class Outgoing(val people: People, val subject: String?, val body: String, val threadId: String?, val file: File?)

    fun list(query: String?, max: Int, cursor: String?): Page
    fun message(id: String): JSONObject
    /** [Page.next] is set when older messages of a very long conversation were left out. */
    fun thread(id: String): Page
    fun attachment(messageId: String, partId: String, limit: Int): ByteArray

    /** [beforeSend] runs last, just before anything leaves the phone. */
    fun send(mail: Outgoing, beforeSend: () -> Unit)
    fun check()
}

/** Gmail's web and API identifiers are the hexadecimal form of the numbers its mail server uses. */
internal object GmailId {
    private const val HEX = 16
    fun toServer(id: String): Long = runCatching { java.lang.Long.parseUnsignedLong(id, HEX) }.getOrNull()
        ?: throw ComposioFailure(ComposioError.NOT_FOUND)
    fun fromServer(id: Long): String = java.lang.Long.toHexString(id)
}

/**
 * Mail connections cannot be interrupted while they wait for the network. The work therefore runs on its own thread:
 * the owner's Stop returns at once, and work that was already stopped may finish reading but never sends.
 */
internal object Detached {
    /** Stop and the start of a send compete for one step: whichever comes first wins, and the other cannot happen. */
    class Gate {
        private enum class State { OPEN, STOPPED, SENDING }
        private val state = java.util.concurrent.atomic.AtomicReference(State.OPEN)
        fun stop() { state.compareAndSet(State.OPEN, State.STOPPED) }
        /** True once, and only when Stop did not come first. */
        fun startSending(): Boolean = state.compareAndSet(State.OPEN, State.SENDING)
    }

    fun <T> run(work: (Gate) -> T): T {
        val gate = Gate()
        val task = java.util.concurrent.FutureTask(ComposioCalls.carried { work(gate) })
        Thread(task, "eagle-mail").apply { isDaemon = true }.start()
        return try { task.get() } catch (e: java.util.concurrent.ExecutionException) {
            throw e.cause ?: e
        } catch (e: InterruptedException) {
            gate.stop()
            throw e
        }
    }
}
