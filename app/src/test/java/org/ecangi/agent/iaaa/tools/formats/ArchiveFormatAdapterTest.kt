package org.ecangi.agent.iaaa.tools.formats

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ArchiveFormatAdapterTest {
    @get:Rule val folder = TemporaryFolder()
    private val adapter = ArchiveFormatAdapter(listOf(TextFormatAdapter(), OfficeFormatAdapter()))

    private fun archive(vararg files: Pair<String, ByteArray>): File = archive(files.toList())

    private fun archive(files: List<Pair<String, ByteArray>>) = File.createTempFile("zip-", ".zip", folder.root).also {
        ZipOutputStream(it.outputStream()).use { out ->
            files.forEach { (name, body) -> out.putNextEntry(ZipEntry(name)); out.write(body); out.closeEntry() }
        }
    }

    private fun text(file: File) = runBlocking { adapter.extractText(file) }

    @Test fun filesAreNamedAndReadableOnesAreRead() {
        val inner = archive("deep.txt" to "hidden".toByteArray())
        val said = text(archive("تقارير/ملخص.txt" to "الدخل 500".toByteArray(), "app.apk" to byteArrayOf(1),
            "more.zip" to inner.readBytes(), "bad.docx" to byteArrayOf(1, 2)))
        assertTrue(said, said.startsWith("ZIP archive with 4 files."))
        assertTrue(said, said.contains("== تقارير/ملخص.txt ==\nالدخل 500"))
        assertTrue(said, said.contains("- app.apk") && !said.contains("== app.apk") && !said.contains("hidden"))
        assertTrue(said, said.contains("== bad.docx ==\n(could not be read"))
    }

    @Test fun aNameThatPointsOutsideIsOnlyWordsAndNothingIsWritten() {
        val before = folder.root.walkTopDown().count()
        val said = text(archive("../../evil.txt" to "x".toByteArray(), "a\u202Egpj.txt" to "y".toByteArray()))
        assertTrue(said, said.contains("- ../../evil.txt") && !said.contains('\u202E'))
        assertEquals(before + 1, folder.root.walkTopDown().count())
        assertFalse(File(folder.root.parentFile, "evil.txt").exists())
    }

    @Test fun aSmallFileThatSwellsIsRefusedAndTheRestIsStillRead() {
        val said = text(archive("bomb.txt" to ByteArray(9 * 1024 * 1024), "ok.txt" to "fine".toByteArray()))
        assertTrue(said, said.contains("== bomb.txt ==\n(could not be read") && said.contains("== ok.txt ==\nfine"))
    }

    @Test fun manyFilesAreAllNamedButOnlySomeOpened() {
        val said = text(archive((1..25).map { "f$it.txt" to "body$it".toByteArray() }))
        assertTrue(said.contains("- f25.txt") && said.contains("body20") && !said.contains("body21"))
        assertTrue(said.contains("left unopened"))
    }

    @Test fun sanitisedAndTruncatedArchiveNamesCannotAliasDistinctFiles() {
        val prefix = "x".repeat(170)
        val said = text(archive(
            (prefix + "first.txt") to "one".toByteArray(),
            (prefix + "second.txt") to "two".toByteArray(),
            "a\u202Eb.txt" to "three".toByteArray(),
            "a b.txt" to "four".toByteArray()))
        val labels = said.lineSequence().filter { it.startsWith("== ") }.toList()
        assertEquals(4, labels.size)
        assertEquals(4, labels.distinct().size)
        assertTrue(said.contains("one") && said.contains("two") && said.contains("three") && said.contains("four"))
    }


    @Test fun archiveLabelsMustNotEndWithHalfOfASupplementaryCharacter() {
        val label = ArchiveFormatAdapter.shown("x".repeat(159) + "😀.txt")
        assertFalse(label.lastOrNull()?.isHighSurrogate() == true)
    }

    @Test fun failedReadersStillConsumeTheArchivesSharedUncompressedByteBudget() = runBlocking {
        var entered = 0
        val corrupt = object : FileFormatAdapter {
            override fun supports(file: File) = file.extension == "txt"
            override suspend fun extractText(file: File): String {
                entered++
                error("synthetic unreadable fixture")
            }
        }
        val bytes = ByteArray(OfficeFormatAdapter.PART_LIMIT.toInt())
        val file = archive((1..6).map { "bad$it.txt" to bytes })
        val shown = ArchiveFormatAdapter(listOf(corrupt)).extractText(file)
        assertEquals(5, entered)
        assertTrue(shown.contains("left unopened"))
    }
}
