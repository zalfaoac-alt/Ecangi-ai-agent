package org.ecangi.agent.iaaa.photos

import java.security.MessageDigest

/**
 * The pure part of the photo tools (tested): one photo's facts, filtering, exact and look-alike duplicates, and
 * which copy to suggest keeping. Nothing here touches the phone; nothing is ever deleted by this code.
 */
object PhotoLogic {
    data class Photo(val id: Long, val name: String, val album: String, val path: String, val taken: Long, val size: Long,
                     val width: Int, val height: Int, val mime: String, val trashed: Boolean = false) {
        val screenshot get() = album.contains("screenshot", true) || name.contains("screenshot", true) || path.contains("Screenshots", true)
        val pixels get() = width.toLong() * height
    }

    data class Filter(val text: String = "", val album: String = "", val from: Long? = null, val to: Long? = null,
                      val screenshots: Boolean? = null, val minBytes: Long? = null, val maxBytes: Long? = null, val trashed: Boolean = false)

    fun matches(p: Photo, f: Filter): Boolean =
        p.trashed == f.trashed &&
            (f.text.isBlank() || p.name.contains(f.text, true) || p.album.contains(f.text, true)) &&
            (f.album.isBlank() || p.album.equals(f.album, true) || p.path.contains(f.album, true)) &&
            (f.from == null || p.taken >= f.from) && (f.to == null || p.taken <= f.to) &&
            (f.screenshots == null || p.screenshot == f.screenshots) &&
            (f.minBytes == null || p.size >= f.minBytes) && (f.maxBytes == null || p.size <= f.maxBytes)

    /** Album name the owner gave, made safe as a folder under Pictures/ (no "..", no slashes). */
    fun safeAlbum(name: String): String? = name.trim().replace(Regex("[\\\\/:*?\"<>|]"), " ").replace(Regex("\\s+"), " ")
        .trim().takeIf { it.isNotEmpty() && it != "." && it != ".." && it.length <= 60 }

    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** Difference hash from a 9×8 grey image (row by row): near-identical pictures get near-identical hashes. */
    fun dHash(grey9x8: IntArray): Long {
        require(grey9x8.size == 72)
        var h = 0L
        for (y in 0 until 8) for (x in 0 until 8) { h = h shl 1; if (grey9x8[y * 9 + x] > grey9x8[y * 9 + x + 1]) h = h or 1L }
        return h
    }

    fun distance(a: Long, b: Long) = java.lang.Long.bitCount(a xor b)

    data class Hashed(val photo: Photo, val sha: String, val dhash: Long?)

    /** Groups of the same picture: identical files, then (if [similar]) look-alikes within [maxDistance] bits. */
    fun groups(items: List<Hashed>, similar: Boolean, maxDistance: Int = 5, active: () -> Unit = {}): List<List<Hashed>> {
        active()
        val exact = items.groupBy { it.sha }.values.toList()
        if (!similar) return exact.filter { it.size > 1 }
        // Treat byte-identical files as one unit; resized variants can join that same group.
        // Compare to every distinct hash already in a cluster so a chain of small differences
        // cannot silently group two perceptually distant pictures.
        data class Cluster(val files: MutableList<Hashed>, val hashes: MutableList<Long>)
        val clusters = mutableListOf<Cluster>()
        for (unit in exact) {
            active()
            val hash = unit.firstNotNullOfOrNull { it.dhash }
            val match = if (hash == null) null else clusters.firstOrNull { cluster ->
                cluster.hashes.isNotEmpty() && cluster.hashes.all { distance(it, hash) <= maxDistance }
            }
            if (match == null) clusters += Cluster(unit.toMutableList(), listOfNotNull(hash).toMutableList())
            else {
                match.files.addAll(unit)
                if (hash != null) match.hashes.add(hash)
            }
        }
        active()
        return clusters.map { it.files.toList() }.filter { it.size > 1 }
    }

    data class DuplicateCounts(val exactExtraCopies: Int, val similarPhotos: Int)

    /** Byte-identical extras are counted within each SHA unit, even inside a mixed look-alike cluster. */
    fun duplicateCounts(groups: List<List<Hashed>>, active: () -> Unit = {}): DuplicateCounts {
        var exact = 0
        var similar = 0
        for (group in groups) {
            active()
            val units = group.groupingBy(Hashed::sha).eachCount()
            exact += units.values.sumOf { it - 1 }
            if (units.size > 1) similar += group.size
        }
        active()
        return DuplicateCounts(exact, similar)
    }

    /** The copy to suggest keeping: the sharpest (most pixels), then the biggest file, then the oldest. */
    fun keep(group: List<Hashed>): Hashed = group.sortedWith(compareByDescending<Hashed> { it.photo.pixels }
        .thenByDescending { it.photo.size }.thenBy { it.photo.taken }).first()
}
