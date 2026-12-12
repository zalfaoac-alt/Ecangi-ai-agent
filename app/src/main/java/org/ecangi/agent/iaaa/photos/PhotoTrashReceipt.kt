package org.ecangi.agent.iaaa.photos

import org.ecangi.agent.iaaa.execution.StepVerifier
import org.json.JSONObject
import java.security.MessageDigest

/** Android confirmation permits the change; only read-back of the same item proves its effect. */
internal object PhotoTrashReceipt {
    data class Snapshot(val target: String, val generation: Long, val trashed: Boolean)

    data class Batch(val changed: Int, val already: Int, val unconfirmed: Int) {
        fun json(ids: List<Long>, toTrash: Boolean) = JSONObject().put("requested", ids.size)
            .put(if (toTrash) "trashed" else "restored", changed).put("already_in_state", already)
            .put("unconfirmed", unconfirmed).put("trash_state_read_back", true).put("target_trashed", toTrash)
            .put("requested_ids_sha256", identity(ids))
            .put("note", "Only read-back changes count. Already in state is not a new action. Do not automatically retry unconfirmed items.")
            .toString()
    }

    fun ids(arguments: JSONObject?): List<Long>? {
        val array = arguments?.optJSONArray("ids") ?: return null
        if (array.length() !in 1..500) return null
        return (0 until array.length()).map { index ->
            when (val id = array.opt(index)) { is Int -> id.toLong(); is Long -> id; else -> return null }
        }.distinct().takeIf { list -> list.all { it > 0 } }
    }

    private fun identity(ids: List<Long>): String = MessageDigest.getInstance("SHA-256")
        .digest(ids.sorted().joinToString(",").toByteArray(Charsets.US_ASCII)).joinToString("") { "%02x".format(it) }

    suspend fun apply(
        ids: List<Long>, toTrash: Boolean, read: (Long) -> Snapshot?, confirm: suspend (List<String>) -> Boolean, checkActive: () -> Unit
    ): Batch? {
        val before = ids.map { id -> checkActive(); read(id) ?: return null }
        if (before.map { it.target }.toSet().size != ids.size) return null
        val changes = before.filter { it.trashed != toTrash }.map { it.target }
        checkActive()
        if (changes.isNotEmpty() && !confirm(changes)) return null
        var already = 0
        var changed = 0
        for ((i, initial) in before.withIndex()) {
            checkActive()
            val after = read(ids[i]) ?: continue
            if (after.target != initial.target || after.generation != initial.generation || after.trashed != toTrash) continue
            if (initial.trashed != toTrash) changed++ else already++
        }
        return Batch(changed, already, ids.size - changed - already)
    }

    fun verdict(tool: String, json: JSONObject?, arguments: JSONObject?): StepVerifier.Verdict {
        fun outcome(status: StepVerifier.Status, reason: String) = StepVerifier.Verdict(status, reason)
        val toTrash = tool == "photos_trash"
        val unverified = outcome(StepVerifier.Status.UNCONFIRMED, "no matching photo trash-state read-back")
        if (json?.has("error") == true) return StepVerifier.Verdict(false, "the photo tool reported an error")
        if (json?.opt("trash_state_read_back") != true || json.opt("target_trashed") != toTrash) return unverified
        val requested = (json.opt("requested") as? Int)?.takeIf { it in 1..500 } ?: return unverified
        fun count(key: String) = (json.opt(key) as? Int)?.takeIf { it in 0..requested }
        val changed = count(if (toTrash) "trashed" else "restored") ?: return unverified
        val already = count("already_in_state") ?: return unverified
        val unknown = count("unconfirmed") ?: return unverified
        if (changed + already + unknown != requested) return unverified
        if (arguments != null) {
            val targetIds = ids(arguments) ?: return unverified
            if (targetIds.size != requested || identity(targetIds) != json.opt("requested_ids_sha256")) return unverified
        }
        return when {
            unknown == requested -> unverified
            unknown > 0 -> outcome(StepVerifier.Status.PARTIAL, "only ${changed + already} of $requested photo states confirmed")
            changed == 0 -> outcome(StepVerifier.Status.EXECUTED, "already in the requested state; nothing changed")
            arguments != null -> outcome(StepVerifier.Status.VERIFIED, "requested photo states read back after Android approval")
            else -> outcome(StepVerifier.Status.EXECUTED, "reported read-back; original photos not independently matched")
        }
    }
}
