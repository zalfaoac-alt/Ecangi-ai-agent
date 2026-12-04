package org.ecangi.agent.iaaa.photos

import org.json.JSONObject

/** A MediaStore update count is not evidence of a move. Compare the same readable item before and after. */
internal object PhotoMoveReceipt {
    data class Location(val relativePath: String, val bytes: Long)
    enum class Item { MOVED, ALREADY_THERE, UNCONFIRMED }
    data class Batch(val requested: Int, val moved: Int, val alreadyThere: Int, val unconfirmed: Int) {
        fun json(album: String): String = JSONObject().put("requested", requested)
            .put("moved", moved).put("already_at_destination", alreadyThere).put("unconfirmed", unconfirmed)
            .put("destination_read_back", true).put("album", album)
            .put("note", "Counts reflect checks of the same readable MediaStore items in the destination. " +
                "Already there is not a move. Never retry unconfirmed items automatically.").toString()
    }

    fun classify(before: Location?, after: Location?, destination: String, writeAccepted: Boolean): Item {
        if (before == null || after == null || after.relativePath != destination ||
            before.bytes <= 0 || after.bytes != before.bytes) return Item.UNCONFIRMED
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
