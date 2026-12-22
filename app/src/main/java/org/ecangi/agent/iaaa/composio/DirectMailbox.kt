package org.ecangi.agent.iaaa.composio

import org.json.JSONArray
import org.json.JSONObject

/** What the direct route needs from a mailbox. Messages come back in the shape the Gmail readers already accept. */
internal interface DirectMailbox {
    class Page(val messages: JSONArray, val next: String?)
    class File(val name: String, val mime: String, val bytes: ByteArray)
    class Outgoing(val to: List<String>, val cc: List<String>, val bcc: List<String>, val subject: String?,
                   val body: String, val threadId: String?, val file: File?)

    fun list(query: String?, max: Int, cursor: String?): Page
    fun message(id: String): JSONObject
    fun thread(id: String): JSONArray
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
