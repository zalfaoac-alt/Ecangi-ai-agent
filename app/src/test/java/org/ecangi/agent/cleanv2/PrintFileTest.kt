package org.ecangi.agent.cleanv2

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrintFileTest {
    @Test fun tablesAndHeadingsArePrintedAndNothingInTheFileCanRun() {
        val html = PrintFile.html("<b>.xlsx", listOf(
            FilePage.Grid("ورقة", listOf(listOf("الصنف", "<script>x()</script>"))),
            FilePage.Document(listOf(WordBlock.Heading(1, "عنوان"), WordBlock.Item("بند"), WordBlock.Paragraph("a\nb"))),
            FilePage.Words("كلام & كلام")))
        listOf("<td dir=\"auto\">الصنف</td>", "<h2 dir=\"auto\">ورقة</h2>", "<h2 dir=\"auto\">عنوان</h2>", "• بند", "a<br>b", "كلام &amp; كلام")
            .forEach { assertTrue(it, it in html) }
        assertFalse("<script>" in html)
        assertFalse("<b>" in html)
    }

    @Test fun aPictureIsPrintedAsAPicture() = assertTrue("<img src=\"data:x\">" in PrintFile.html("a.png", emptyList(), "data:x"))
}
