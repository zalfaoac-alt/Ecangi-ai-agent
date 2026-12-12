package org.ecangi.agent.iaaa.photos

import org.json.JSONObject
import java.security.MessageDigest

/** A MediaStore update count is not evidence of a move. Compare the same readable item before and after. */
internal object PhotoMoveReceipt {
    data class Location(val relativePath: String, val bytes: Long, val generationAdded: Long,
                        val generationModified: Long, val storeVersion: String) {
        fun valid() = relativePath.isNotBlank() && bytes > 0 && generationAdded > 0 &&
            generationModified >= generationAdded && storeVersion.isNotBlank()
    }
    enum class Item { MOVED, ALREADY_THERE, UNCONFIRMED }
    data class Batch(val requested: Int, val moved: Int, val alreadyThere: Int, val unconfirmed: Int) {
        fun json(album: String, ids: List<Long>? = null): String = JSONObject().put("requested", requested)
            .put("moved", moved).put("already_at_destination", alreadyThere).put("unconfirmed", unconfirmed)
            .put("destination_read_back", true).put("album", album)
            .apply { ids?.let { put("requested_ids_sha256", fingerprint(it)) } }
            .put("note", "Counts reflect checks of the same readable MediaStore items in the destination. " +
                "Already there is not a move. Never retry unconfirmed items automatically.").toString()
    }

    data class Request(val album: String, val ids: List<Long>) {
        val identity: String get() = fingerprint(ids)
    }

    fun request(args: JSONObject?): Request? {
        val array = args?.optJSONArray("ids") ?: return null
        if (array.length() !in 1..500) return null
        val ids = (0 until array.length()).map { i ->
            when (val id = array.opt(i)) { is Int -> id.toLong(); is Long -> id; else -> return null }
        }.distinct()
        if (ids.any { it <= 0 }) return null
        val album = (args.opt("album") as? String)?.let(PhotoLogic::safeAlbum) ?: return null
        return Request(album, ids)
    }

    private fun fingerprint(ids: List<Long>): String =
        MessageDigest.getInstance("SHA-256").digest(ids.sorted().joinToString(",").toByteArray(Charsets.US_ASCII))
            .joinToString("") { "%02x".format(it) }

    fun classify(before: Location?, after: Location?, destination: String, writeAccepted: Boolean): Item {
        if (before == null || after == null || after.relativePath != destination ||
            !before.valid() || !after.valid() || after.bytes != before.bytes ||
            before.generationAdded != after.generationAdded || before.storeVersion != after.storeVersion) return Item.UNCONFIRMED
        if (before.relativePath == destination) return Item.ALREADY_THERE
        return if (writeAccepted) Item.MOVED else Item.UNCONFIRMED
    }

    fun batch(results: List<Item>): Batch = Batch(results.size, results.count { it == Item.MOVED },
        results.count { it == Item.ALREADY_THERE }, results.count { it == Item.UNCONFIRMED })

    /** The persistent verifier uses the same receipt contract; reject missing/contradictory counters. */
    fun parse(j: JSONObject?): Batch? {
        if (j?.opt("destination_read_back") != true) return null
        val requested = (j.opt("requested") as? Int)?.takeIf { it in 1..500 } ?: return null
        val moved = (j.opt("moved") as? Int)?.takeIf { it in 0..requested } ?: return null
        val already = (j.opt("already_at_destination") as? Int)?.takeIf { it in 0..requested } ?: return null
        val unknown = (j.opt("unconfirmed") as? Int)?.takeIf { it in 0..requested } ?: return null
        return Batch(requested, moved, already, unknown).takeIf { moved + already + unknown == requested }
    }
}
