package org.ecangi.agent.iaaa.meaning

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.PriorityQueue

/**
 * Cuts a text into the pieces the meaning model was trained on: the SentencePiece file that comes with it (byte-pair
 * merges, best score first, unknown letters as their bytes). The 262,144 pieces stay in flat arrays, about 9 MB.
 */
internal class PieceTokenizer(model: ByteArray) {
    private val from: IntArray
    private val length: IntArray
    private val score: FloatArray
    private val bytes: ByteArray
    private val table: IntArray
    private val mask: Int
    private val raw = IntArray(BYTES) { -1 }
    /** Pieces that are always taken whole, such as a mark of a page, and never joined to what stands beside them. */
    private val whole = HashSet<Int>()
    private val longestWhole: Int

    init {
        val starts = ArrayList<Int>(EXPECTED); val lengths = ArrayList<Int>(EXPECTED); val scores = ArrayList<Float>(EXPECTED); val kinds = ArrayList<Int>(EXPECTED)
        val file = Wire(model, 0, model.size)
        while (file.next()) {
            if (file.field != 1 || file.kind != Wire.BLOCK) { file.skip(); continue }
            val piece = file.block()
            var start = 0; var size = 0; var value = 0f; var type = NORMAL
            while (piece.next()) when {
                piece.field == 1 && piece.kind == Wire.BLOCK -> piece.block().let { start = it.at; size = it.end - it.at }
                piece.field == 2 && piece.kind == Wire.FIXED -> value = piece.float()
                piece.field == 3 && piece.kind == Wire.NUMBER -> type = piece.number().toInt()
                else -> piece.skip()
            }
            starts += start; lengths += size; scores += value; kinds += type
        }
        require(starts.size > BYTES) { "not a piece file" }
        bytes = model; from = starts.toIntArray(); length = lengths.toIntArray(); score = scores.toFloatArray()
        mask = Integer.highestOneBit(from.size) * 4 - 1
        table = IntArray(mask + 1) { -1 }
        for (id in from.indices) when (kinds[id]) {
            BYTE -> String(bytes, from[id] + 3, 2, Charsets.US_ASCII).toIntOrNull(16)?.let { raw[it] = id }   // <0x41>
            NORMAL, OWN -> {
                var slot = hash(bytes, from[id], from[id] + length[id]) and mask
                while (table[slot] >= 0) slot = (slot + 1) and mask
                table[slot] = id
                if (kinds[id] == OWN) whole += id
            }
        }
        longestWhole = whole.maxOfOrNull { length[it] } ?: 0
    }

    /** At most [most] pieces, between the marks the model expects. Runs of space and new lines are one space. */
    fun encode(text: String, most: Int = MOST): LongArray {
        val letters = text.trim().replace(SPACES, SPACE).toByteArray(Charsets.UTF_8)
        val pieces = merge(letters)
        val kept = pieces.take((most - 2).coerceAtLeast(0))
        return LongArray(kept.size + 2).also { out -> out[0] = START; kept.forEachIndexed { i, id -> out[i + 1] = id.toLong() }; out[kept.size + 1] = END }
    }

    private class Pair(val left: Int, val right: Int, val end: Int, val score: Float)

    private fun merge(text: ByteArray): List<Int> {
        if (text.isEmpty()) return emptyList()
        // One symbol for each letter, named by its first byte: [end] of it, and the symbols beside it.
        val end = IntArray(text.size); val before = IntArray(text.size) { -1 }; val after = IntArray(text.size) { -1 }
        val fixed = BooleanArray(text.size)
        var last = -1; var at = 0
        while (at < text.size) {
            val taken = wholeAt(text, at)
            end[at] = if (taken > 0) at + taken else (at + width(text[at])).coerceAtMost(text.size)
            fixed[at] = taken > 0; before[at] = last
            if (last >= 0) after[last] = at
            last = at; at = end[at]
        }
        val open = PriorityQueue<Pair> { a, b -> if (a.score != b.score) b.score.compareTo(a.score) else a.left.compareTo(b.left) }
        fun offer(left: Int, right: Int) {
            if (left < 0 || right < 0 || fixed[left] || fixed[right]) return
            val id = find(text, left, end[right])
            if (id >= 0) open += Pair(left, right, end[right], score[id])
        }
        var i = 0
        while (i >= 0) { offer(i, after[i]); i = after[i] }
        while (true) {
            val p = open.poll() ?: break
            if (end[p.left] != p.right || end[p.right] != p.end) continue   // one of the two was merged meanwhile
            end[p.left] = p.end; end[p.right] = -1
            after[p.left] = after[p.right]
            if (after[p.left] >= 0) before[after[p.left]] = p.left
            offer(before[p.left], p.left); offer(p.left, after[p.left])
        }
        val out = ArrayList<Int>()
        i = 0
        while (i >= 0) {
            val id = find(text, i, end[i])
            if (id >= 0) out += id else for (b in i until end[i]) out += raw[text[b].toInt() and BYTE_MASK].coerceAtLeast(UNKNOWN)
            i = after[i]
        }
        return out
    }

    /** The length of the longest whole piece that begins here, or 0. */
    private fun wholeAt(text: ByteArray, at: Int): Int =
        (minOf(longestWhole, text.size - at) downTo 1).firstOrNull { find(text, at, at + it) in whole } ?: 0

    private fun width(first: Byte): Int = (first.toInt() and BYTE_MASK).let { if (it < 0x80) 1 else if (it < 0xE0) 2 else if (it < 0xF0) 3 else 4 }

    private fun find(text: ByteArray, start: Int, end: Int): Int {
        var slot = hash(text, start, end) and mask
        while (table[slot] >= 0) {
            val id = table[slot]
            if (length[id] == end - start && (0 until length[id]).all { bytes[from[id] + it] == text[start + it] }) return id
            slot = (slot + 1) and mask
        }
        return -1
    }

    private fun hash(b: ByteArray, start: Int, end: Int): Int {
        var h = HASH
        for (i in start until end) h = (h xor (b[i].toInt() and BYTE_MASK)) * PRIME
        return h xor (h ushr 15)
    }

    /** The few forms of a protocol buffer that the file uses. */
    private class Wire(private val b: ByteArray, var at: Int, val end: Int) {
        var field = 0; var kind = 0
        fun next(): Boolean { if (at >= end) return false; val tag = number().toInt(); field = tag ushr 3; kind = tag and 7; return true }
        fun number(): Long { var out = 0L; var shift = 0
            while (true) { val x = b[at++].toInt(); out = out or ((x and 0x7F).toLong() shl shift); if (x >= 0) return out; shift += 7 } }
        fun float(): Float = ByteBuffer.wrap(b, at, 4).order(ByteOrder.LITTLE_ENDIAN).float.also { at += 4 }
        fun block(): Wire { val size = number().toInt(); require(size >= 0 && at + size <= end) { "broken piece file" }; return Wire(b, at, at + size).also { at += size } }
        fun skip() { when (kind) { NUMBER -> number(); BLOCK -> block(); FIXED -> at += 4; LONG -> at += 8; else -> error("broken piece file") } }
        companion object { const val NUMBER = 0; const val LONG = 1; const val BLOCK = 2; const val FIXED = 5 }
    }

    companion object {
        const val MOST = 512
        private const val START = 2L
        private const val END = 1L
        private const val UNKNOWN = 3
        private const val NORMAL = 1
        private const val OWN = 4
        private const val BYTE = 6
        private const val BYTES = 256
        private const val BYTE_MASK = 0xFF
        private const val EXPECTED = 262_144
        private const val HASH = -2128831035
        private const val PRIME = 16777619
        private const val SPACE = "\u2581"
        private val SPACES = Regex("\\s+")
    }
}
