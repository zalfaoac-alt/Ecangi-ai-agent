package org.ecangi.agent.iaaa

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import org.ecangi.agent.iaaa.documents.PhonePdf
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit

/** Another process: it is killed while the phone holds the copy of a PDF, or it ends as it should. */
internal object KilledWhileReading {
    const val KILLED = 41

    @JvmStatic fun main(args: Array<String>) {
        PhonePdf.checked(File(args[0])) { copy ->
            check(copy.readBytes().contentEquals(File(args[0]).readBytes()))
            if (args[1] == "killed") Runtime.getRuntime().halt(KILLED)
        }
    }
}

class ScratchCopiesTest {
    @get:Rule val folder = TemporaryFolder()
    private val temporary by lazy { folder.newFolder("tmp") }
    private val his by lazy {
        File(folder.root, "his.pdf").also { file -> PDDocument().use { it.addPage(PDPage()); it.save(file) } }
    }

    private fun process(end: String): Int {
        val java = File(System.getProperty("java.home"), "bin/java").path
        val run = ProcessBuilder(java, "-Djava.io.tmpdir=$temporary", "-cp", System.getProperty("java.class.path"),
            KilledWhileReading::class.java.name, his.path, end)
            .redirectErrorStream(true).redirectOutput(File(folder.root, "$end.log")).start()
        assertTrue(run.waitFor(1, TimeUnit.MINUTES))
        return run.exitValue()
    }

    private fun copies() = temporary.walkTopDown().filter { it.isFile && it.extension == "pdf" }.toList()

    /** Dot's witness: no code runs at the end of a killed process, so the next start removes what it left. */
    @Test fun theCopyLeftByAKilledProcessIsRemovedAtTheNextStart() {
        val bytes = his.readBytes()
        val other = File(temporary, "eagle-notes.pdf").apply { writeText("not a scratch copy") }
        assertEquals(KilledWhileReading.KILLED, process("killed"))
        assertArrayEquals("the copy of his file stayed", bytes, copies().single { it != other }.readBytes())
        ScratchCopies.clear(temporary)
        assertEquals("only what is ours went away", listOf(other), copies())
        assertArrayEquals(bytes, his.readBytes())
    }

    @Test fun aReadingThatEndsLeavesNoCopy() {
        assertEquals(File(folder.root, "done.log").takeIf { it.exists() }?.readText(), 0, process("done"))
        assertEquals(emptyList<File>(), copies())
    }

    @Test fun afterClearingANewCopyCanBeMadeAndClearingNothingIsFine() {
        ScratchCopies.clear(temporary)
        ScratchCopies.create("one", ".txt", temporary).writeText("x")
        ScratchCopies.clear(temporary)
        assertTrue(ScratchCopies.create("two", ".txt", temporary).isFile)
    }

    /** The cleaning is worth nothing when it is not the first thing of a start, or when a copy is made elsewhere. */
    @Test fun theStartClearsFirstAndTheReadersUseTheFolder() {
        val main = File("src/main/java/org/ecangi/agent")
        val start = File(main, "IgnacioApplication.kt").readLines().map { it.trim() }
        assertTrue(start[start.indexOf("super.onCreate()") + 1].startsWith(
            "org.ecangi.agent.iaaa.ScratchCopies.clear("))
        listOf("documents/PhonePdf.kt", "tools/ReadDocumentNativeTool.kt", "tools/formats/ArchiveFormatAdapter.kt")
            .forEach {
            val source = File(main, "iaaa/$it").readText()
            assertTrue(it, "ScratchCopies.create(" in source && "File.createTempFile(" !in source)
        }
        listOf("composio/GmailAttachmentFiles.kt", "promises/CommitmentAndroidPorts.kt").forEach {
            assertTrue(it, "ScratchCopies.folder(" in File(main, "iaaa/$it").readText())
        }
    }
}
