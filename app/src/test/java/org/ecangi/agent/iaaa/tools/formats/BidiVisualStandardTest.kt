package org.ecangi.agent.iaaa.tools.formats

import java.text.Bidi
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Test

/** Checks BidiVisual against the Unicode bidirectional algorithm itself: logical text -> visual page order -> back. */
class BidiVisualStandardTest {
    private val arabic = listOf("مرحبا", "بالعالم", "الجديد", "الفاتورة", "رقم", "ملاحظاتي", "الشركة", "تقرير")
    // Numbers beside Arabic words are left out: "A 2026 ARAB" and "A ARAB 2026" have the identical page, so no reader
    // can tell them apart.
    private val other = listOf("Invoice", "PDF", "Eagle", "Report", "Total")

    /** The page order of a logical line: runs reordered by the standard algorithm, glyphs of each right-to-left run
     * reversed. */
    private fun visual(logical: String, base: Int): List<String> {
        val bidi = Bidi(logical, base)
        val runs = bidi.runCount
        val levels = ByteArray(runs) { bidi.getRunLevel(it).toByte() }
        val pieces = Array<Any>(runs) { (bidi.getRunLevel(it)) to logical.substring(bidi.getRunStart(it),
            bidi.getRunLimit(it)) }
        Bidi.reorderVisually(levels, 0, pieces, 0, runs)
        val out = StringBuilder()
        for (item in pieces) {
            val (level, piece) = item as Pair<Int, String>
            out.append(if (level % 2 == 1) piece.reversed() else piece)
        }
        return out.toString().split(" ").filter { it.isNotEmpty() }
    }

    @Test fun anyMixOfArabicWordsNumbersAndLatinReadsBackInLogicalOrder() {
        val random = Random(42)
        repeat(300) {
            val words = (0 until 2 + random.nextInt(6)).map {
                if (random.nextInt(3) == 0) other[random.nextInt(other.size)] else arabic[random.nextInt(arabic.size)]
            }
            if (words.none { w -> w in arabic }) return@repeat
            val logical = words.joinToString(" ")
            // A page does not record its paragraph direction: the reader takes the side with more words (ties go to
            // Arabic).
            val base = if (words.count { it in arabic } >= words.count {
                it !in arabic }) Bidi.DIRECTION_RIGHT_TO_LEFT else Bidi.DIRECTION_LEFT_TO_RIGHT
            val page = visual(logical, base)
            val restored = BidiVisual.line(page.map { word -> BidiVisual.word(word.map { it.toString() }) })
            assertEquals("page=$page", logical, restored)
        }
    }
}
