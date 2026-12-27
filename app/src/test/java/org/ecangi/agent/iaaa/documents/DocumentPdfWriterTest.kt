package org.ecangi.agent.iaaa.documents

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import java.util.concurrent.CancellationException

class DocumentPdfWriterTest {
    @Test fun aPdfThatIsNotFinishedLeavesNoFileBehind() {
        val file = File.createTempFile("stopped", ".pdf").apply { delete() }
        assertThrows(RuntimeException::class.java) {
            DocumentPdfWriter.write(file, DocumentRequestTest.parseBlocks("pdf")) {
                throw CancellationException("stop") }
        }
        assertFalse(file.exists())
    }
}
