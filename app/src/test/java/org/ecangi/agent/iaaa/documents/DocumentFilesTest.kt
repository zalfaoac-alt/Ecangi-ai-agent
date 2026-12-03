package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.iaaa.documents.DocumentRequestTest.Companion.parseBlocks
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class DocumentFilesTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun writer() = DocumentFiles(tmp.root, { file, _, _ -> file.writeText("Invalid PDF"); 2 }, { 2 })

    @Test fun duplicateTitlesUseAnAvailableSuffixWithoutChangingTheFirstFile() {
        val files = writer()
        val request = parseBlocks("md", "../../تقرير")
        val first = files.create(request)
        val second = files.create(request)
        assertEquals("created/تقرير.md", first.file)
        assertEquals("created/تقرير-2.md", second.file)
        val firstFile = File(tmp.root, first.file)
        assertEquals(first.bytes, firstFile.length())
        assertTrue(firstFile.readText().startsWith("# ../../تقرير"))
        assertEquals(firstFile.readText(), File(tmp.root, second.file).readText())
    }

    @Test fun failedVerificationDoesNotPublishOrLeaveAScratchFile() {
        assertThrows(IllegalArgumentException::class.java) { writer().create(parseBlocks("pdf")) }
        assertTrue(File(tmp.root, "created").walk().none { it.isFile })
    }

    @Test fun concurrentFirstWritesPublishDifferentFiles() {
        val pool = Executors.newFixedThreadPool(2)
        val start = CountDownLatch(1)
        val ready = CountDownLatch(2)
        try {
            val results = List(2) {
                pool.submit<DocumentFiles.Receipt> {
                    val files = writer()
                    ready.countDown()
                    check(start.await(10, TimeUnit.SECONDS))
                    files.create(parseBlocks("md", "Shared title"))
                }
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS))
            start.countDown()
            val names = results.map { it.get(10, TimeUnit.SECONDS).file }.toSet()
            assertEquals(setOf("created/Shared title.md", "created/Shared title-2.md"), names)
            assertEquals(2, File(tmp.root, "created").listFiles().orEmpty().count { it.isFile })
        } finally {
            pool.shutdownNow()
        }
    }
}
