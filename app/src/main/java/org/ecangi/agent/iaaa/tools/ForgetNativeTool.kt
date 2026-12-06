package org.ecangi.agent.iaaa.tools

import android.content.Context
import kotlinx.coroutines.ensureActive
import org.ecangi.agent.iaaa.DenyAllAuthorizations
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.ToolAuthorization
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.coroutines.coroutineContext

/** Uses the existing approval UI and the existing restore/explicit-memory write fence. */
internal class ForgetNativeTool(
    private val memory: SovereignMemory,
    private val authorization: ToolAuthorization = DenyAllAuthorizations(),
    private val context: Context? = null
) : NativeTool {
    override val definition = ToolDefinition(
        "forget", "Move reviewed memory entries, by id or key, to the owner's trash.",
        JSONObject().put("type", "object").put("additionalProperties", false).put("properties", JSONObject()
            .put("id", JSONObject().put("type", "string").put("description", "One entry ID"))
            .put("key", JSONObject().put("type", "string").put("description", "Label of all matching entries")))
    )

    override suspend fun execute(arguments: JSONObject): String {
        val id = (arguments.opt("id") as? String)?.trim().orEmpty()
        val key = (arguments.opt("key") as? String)?.trim().orEmpty()
        if (arguments.length() != 1 || (id.isBlank() == key.isBlank()))
            return failure("INVALID_MEMORY_SELECTOR")
        if (authorization is DenyAllAuthorizations ||
            coroutineContext[org.ecangi.agent.cleanv2.TemporaryChat.Key] != null ||
            coroutineContext[org.ecangi.agent.iaaa.phone.PhoneIntents.UnattendedKey] != null)
            return failure("APPROVAL_REQUIRED_OR_DENIED")
        val selector = arguments.toString()
        val seen = stable<List<SovereignMemory.Entry>?>(null) { matching(id, key) } ?: return failure("MEMORY_RESTORE_PENDING")
        if (seen.isEmpty() || seen.map { it.id }.distinct().size != seen.size)
            return failure("MEMORY_TARGET_NOT_FOUND")
        // An Entry is immutable. ID, exact key/value and timestamp together are the reviewed revision.
        val review = JSONObject(selector).put("reviewed_preview", seen.joinToString("\n\n") {
            "ID: ${quoted(it.id)} · Revision: ${it.timestamp}\nKey: ${quoted(it.key)}\nValue: ${quoted(it.value)}"
        }).put("reviewed_records", JSONArray().apply {
            seen.forEach { put(JSONObject().put("id", it.id).put("key", it.key).put("value", it.value).put("timestamp", it.timestamp)) }
        })
        val descriptor = review.toString()
        val call = NativeToolCall(UUID.randomUUID().toString(), definition.name, descriptor)
        authorization.refusalCode(call, review)?.let { return failure(it) }
        coroutineContext.ensureActive()
        if (descriptor != review.toString() || selector != arguments.toString())
            return failure("MEMORY_REVIEW_CHANGED")
        return stable(failure("MEMORY_RESTORE_PENDING")) {
            if (matching(id, key) != seen) return@stable failure("MEMORY_REVIEW_CHANGED")
            coroutineContext.ensureActive()
            if (ScreenPolicy.stopped.get()) return@stable failure("OWNER_STOPPED")
            val removed = if (id.isNotEmpty()) { if (memory.forget(id)) 1 else 0 } else memory.forgetKey(key)
            if (removed != seen.size) failure("MEMORY_OUTCOME_UNCONFIRMED")
            else JSONObject().put("status", "ok").put("removed", removed).toString()
        }
    }

    private suspend fun matching(id: String, key: String): List<SovereignMemory.Entry> =
        (if (id.isNotEmpty()) memory.recallAll().filter { it.id == id } else memory.recall(key)).sortedBy { it.id }

    private inline fun <T> stable(fallback: T, block: () -> T): T =
        if (context == null) block() else MemoryBackup.stableLocalMemory(context, fallback, block)

    // Show control characters as escapes, so stored text cannot impersonate another row or hide its ID.
    private fun quoted(text: String) = JSONObject.quote(text).map {
        if (Character.getType(it) == Character.FORMAT.toInt()) "\\u" + it.code.toString(16).padStart(4, '0')
        else it.toString()
    }.joinToString("")

    private fun failure(code: String) = JSONObject().put("status", "error").put("reason", code).toString()
}
