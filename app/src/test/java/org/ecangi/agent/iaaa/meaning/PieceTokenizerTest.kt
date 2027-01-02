package org.ecangi.agent.iaaa.meaning

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PieceTokenizerTest {
    companion object {
        /** A tiny piece file in the same form as the real one: 4 marks, 256 bytes, then [pieces] with their scores. */
        fun file(pieces: List<Pair<String, Float>>, whole: List<String> = emptyList()): ByteArray =
            ByteArrayOutputStream().also { out ->
            fun add(text: String, score: Float, type: Int) {
                val t = text.toByteArray()
                val body = byteArrayOf(0x0A, t.size.toByte()) + t + byteArrayOf(0x15) +
                    ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(score).array() +
                        byteArrayOf(0x18, type.toByte())
                out.write(byteArrayOf(0x0A, body.size.toByte())); out.write(body)
            }
            listOf("<pad>", "<eos>", "<bos>", "<unk>").forEach { add(it, 0f, 3) }
            (0..255).forEach { add("<0x%02X>".format(it), 0f, 6) }
            pieces.forEach { (p, s) -> add(p, s, 1) }
            whole.forEach { add(it, 0f, 4) }
            out.write(byteArrayOf(0x12, 2, 8, 1))   // settings of its training: not needed here
        }.toByteArray()
        const val FIRST = 260L
    }

    private val cut = PieceTokenizer(file(listOf("ب" to -10f, "ي" to -11f, "ت" to -12f, "بي" to -2f, "يت" to -1f,
        "بيت" to -3f, "▁" to -9f, "▁بيت" to -4f)))

    @Test fun theBestScoreIsMergedFirstUntilNothingMoreFits() {
        // "يت" before "بي", then "بيت", then with the space before it.
        assertArrayEquals(longArrayOf(2, FIRST + 5, FIRST + 7, 1), cut.encode(" بيت \n  بيت "))
    }

    @Test fun anUnknownLetterIsItsBytes() {
        assertArrayEquals(longArrayOf(2, 4 + 0x41, FIRST + 5, 4 + 0xF0, 4 + 0x9F, 4 + 0x98, 4 + 0x80, 1),
            cut.encode("Aبيت😀"))
    }

    @Test fun aMarkOfAPageIsOnePieceAndIsNotJoinedToAWord() {
        val page = PieceTokenizer(file(listOf("a" to -3f, "<" to -4f, "b" to -5f, ">" to -6f, ">a" to -1f),
            listOf("<b>", "<b>>")))
        assertArrayEquals(longArrayOf(2, FIRST, FIRST + 5, FIRST, FIRST + 1, 1), page.encode("a<b>a<"))
        assertArrayEquals("the longest one", longArrayOf(2, FIRST + 6, 1), page.encode("<b>>"))
    }

    @Test fun aLongTextIsCutAndAnEmptyOneHasOnlyItsMarks() {
        assertEquals(16, cut.encode("بيت ".repeat(100), 16).size)
        assertArrayEquals(longArrayOf(2, 1), cut.encode("  "))
    }

    @Test fun aBrokenFileIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { PieceTokenizer(byteArrayOf(0x0A, 2, 0x10, 1)) }
    }

    /** Dot M6-21, 23. */
    @Test fun theModelsWholeRoomIsUsedAndOfTwoEqualPiecesTheFirstIsJoined() {
        assertEquals(512, cut.encode("بيت ".repeat(900)).size)
        val equal = PieceTokenizer(file(listOf("a" to -3f, "aa" to -1f)))
        assertArrayEquals(longArrayOf(2, FIRST + 1, FIRST, 1), equal.encode("aaa"))
    }
}
