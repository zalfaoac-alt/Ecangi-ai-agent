package org.ecangi.agent.cleanv2

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PrintFileTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun tablesAndHeadingsArePrintedAndNothingInTheFileCanRun() {
        val html = PrintFile.html("<b>.xlsx", listOf(
            FilePage.Grid("ورقة", listOf(listOf("الصنف", "<script>x()</script>"))),
            FilePage.Document(listOf(WordBlock.Heading(1, "عنوان"), WordBlock.Item("بند"),
            WordBlock.Paragraph("a\nb"))),
            FilePage.Words("كلام & كلام")))
        listOf("<td dir=\"auto\">الصنف</td>", "<h2 dir=\"auto\">ورقة</h2>", "<h2 dir=\"auto\">عنوان</h2>", "• بند",
            "a<br>b", "كلام &amp; كلام")
            .forEach { assertTrue(it, it in html) }
        assertFalse("<script>" in html)
        assertFalse("<b>" in html)
    }

    @Test fun aPictureIsPrintedAsAPicture() = assertTrue(
        "<img src=\"data:x\">" in PrintFile.html("a.png", emptyList(), listOf("data:x")))

    /** Dot, PRV-12: a long sheet is printed to its last row. */
    @Test fun everyRowOfALongSheetReachesThePaper() {
        val file = File(folder.root, "l.csv").apply { writeText((1..2500).joinToString("\n") { "row$it,x" }) }
        val html = PrintFile.whole(file.name, runBlocking { FilePages.of(file) })
        (1..2500).forEach { assertTrue("row$it", "<td dir=\"auto\">row$it</td>" in html) }
        assertFalse("nothing is missing, so nothing is said", FilePages.partlyWords() in html)
    }

    @Test fun everyPieceOfALongPictureIsOnThePaperOnce() {
        val html = PrintFile.html("a.png", emptyList(), listOf("data:1", "data:2", "data:3"))
        assertEquals(listOf("data:1", "data:2", "data:3"),
            Regex("src=\"([^\"]*)\"").findAll(html).map { it.groupValues[1] }.toList())
    }

    @Test fun aFileTooLongToReadWholeSaysSoOnThePaper() {
        val file = File(folder.root, "big.txt").apply { writeText("line of words\n".repeat(500_000)) }
        val pages = runBlocking { FilePages.of(file) }
        assertTrue(pages.partly)
        assertEquals(FilePages.partlyWords(), pages.gap())
        assertFalse("the note for the model is not part of his file",
            (0 until pages.count).any { "Tell the owner" in pages.text(it) })
        assertTrue(FilePages.partlyWords() in PrintFile.whole(file.name, pages))
    }
}
