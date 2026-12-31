package org.ecangi.agent.iaaa.documents

import java.io.IOException
import java.io.StringReader
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class PhoneFolderSearchTest {
    private val sub = PhoneFolderSearch.Entry("sub", "فرعي", folder = true)
    private val root = PhoneFolderSearch.Entry("root", "Selected", folder = true)

    private fun find(query: String, offset: Int, children: (String) -> List<PhoneFolderSearch.Entry>,
        open: (PhoneFolderSearch.Entry) -> java.io.Reader) =
        PhoneFolderSearch.find(PhoneFolderSearch.Tree(root.id, children, open), query, offset)

    @Test fun nestedArabicAndMultichunkContentAreFoundWithoutReturningTextOrIdentifiers() {
        val child = PhoneFolderSearch.Entry("opaque", "report.txt", folder = false, plainText = true)
        val result = find("المقطع", 0, children = {
            when (it) { root.id -> listOf(sub); sub.id -> listOf(child); else -> error("ungranted") }
        }, open = { StringReader("x".repeat(4094) + "المقطع private") })
        assertEquals(listOf("فرعي/report.txt"), result.matches)
        assertEquals(1, result.filesExamined)
        assertEquals(0, result.filesNotRead)
        assertNull(result.nextOffset)
        assertFalse(result.toString().contains("private"))
        assertFalse(result.toString().contains("opaque"))
    }

    @Test fun matchesNamesWithoutOpeningFileAndCountsUnsupportedAndUnavailableContent() {
        val rows = listOf(PhoneFolderSearch.Entry("1", "épreuve.pdf", false),
            PhoneFolderSearch.Entry("2", "image.png", false), PhoneFolderSearch.Entry("3", "failure.txt", false, true),
            PhoneFolderSearch.Entry("4", "normal.txt", false, true), sub)
        val result = find("ÉPREUVE", 0, children = {
            if (it == root.id) rows else throw SecurityException("revoked")
        }, open = { e ->
            when (e.id) { "3" -> throw IOException("unreadable"); "4" -> StringReader("no match")
                else -> error("opened unnecessary file") }
        })
        assertEquals(listOf("épreuve.pdf"), result.matches)
        assertEquals(4, result.filesExamined)
        assertEquals(2, result.filesNotRead)
        assertEquals(1, result.foldersNotRead)
    }

    @Test fun cyclesUnsafeNamesAndCancellationNeverEscapeIntoAResult() {
        val rows = listOf(root, sub.copy(name = "../escape"), PhoneFolderSearch.Entry("bad", "x\u202Ey", false, true),
            PhoneFolderSearch.Entry("txt", "normal.txt", false, true))
        assertThrows(CancellationException::class.java) {
            find("needle", 0,
                children = { if (it == root.id) rows else error("unsafe traversal") },
                open = { e -> if (e.id == "txt") throw CancellationException() else error("unsafe read") })
        }
    }

    @Test fun readsBeyondFirstPageAndCountsExactTotalWithStableOrder() {
        val rows = (30 downTo 1).map { PhoneFolderSearch.Entry(it.toString(), "item-%02d".format(it), false) }
        val first = find("item", 0, { rows }, { error("unnecessary read") })
        assertEquals(30, first.totalMatches)
        assertEquals("item-01", first.matches.first())
        val last = find("item", first.nextOffset!!, { rows }, { error("unnecessary read") })
        assertEquals("item-${first.matches.size.plus(1).toString().padStart(2, '0')}", last.matches.first())
        assertEquals("item-30", last.matches.last())
        assertNull(last.nextOffset)
    }
}
