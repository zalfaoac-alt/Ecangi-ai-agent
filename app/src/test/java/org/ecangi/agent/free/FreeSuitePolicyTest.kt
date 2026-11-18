package org.ecangi.agent.free

import org.ecangi.agent.cognitive.EpisodicText
import org.ecangi.agent.export.LocalDocumentExporter
import org.junit.Assert.*
import org.junit.Test

class FreeSuitePolicyTest {
    @Test fun publicWebIsExplicitAndDoesNotNeedApiKey() {
        assertEquals(FreeRoute.PUBLIC_WEB, FreeTierRouter.route("/search open data Lebanon"))
        assertEquals(FreeRoute.PUBLIC_WEB, FreeTierRouter.route("بحث مجاني: مزارع لبنان"))
        assertEquals("open data Lebanon", FreeTierRouter.webQuery("/search open data Lebanon"))
        assertEquals(FreeRoute.PROVIDER_REQUIRED, FreeTierRouter.route("find me something"))
    }

    @Test fun localOcrRequiresUserSelectedImage() {
        assertEquals(FreeRoute.PROVIDER_REQUIRED, FreeTierRouter.route("/ocr", false))
        assertEquals(FreeRoute.LOCAL_OCR, FreeTierRouter.route("/ocr", true))
    }

    @Test fun localDocumentRouteRequiresExplicitCommand() {
        assertEquals(FreeRoute.LOCAL_EXPORT, FreeTierRouter.route("/export PDF"))
        assertEquals(FreeRoute.PROVIDER_REQUIRED, FreeTierRouter.route("write a report"))
    }

    @Test fun compactionIsBoundedAndDoesNotInventContent() {
        val source = listOf("Result: task completed", "Source: task 123")
        val result = EpisodicText.digest(source, 700)
        assertTrue(result.contains("Result: task completed"))
        assertTrue(result.contains("Source: task 123"))
        assertFalse(result.contains("independently verified"))
    }

    @Test fun csvQuotesCellsAndBlocksFormulaExecution() {
        assertEquals("\"'=2+2\"", LocalDocumentExporter.csvCell("=2+2"))
        assertEquals("\"A\"\"B\"", LocalDocumentExporter.csvCell("A\"B"))
        val csv = LocalDocumentExporter.toCsv("| Item | Value |\n| --- | --- |\n| Jam | 5 |")
        assertTrue(csv.contains("\"Item\",\"Value\""))
        assertTrue(csv.contains("\"Jam\",\"5\""))
        assertFalse(csv.contains("\"---\""))
    }
}
