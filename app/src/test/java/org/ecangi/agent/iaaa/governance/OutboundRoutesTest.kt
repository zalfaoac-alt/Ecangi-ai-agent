package org.ecangi.agent.iaaa.governance

import org.ecangi.agent.cleanv2.speaking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** PRC-02, 03, 16, 20: nothing leaves by a way that is not listed, and each listed way has its guard in the code. */
class OutboundRoutesTest {
    private val source = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
    private val files = source.walkTopDown().filter { it.extension == "kt" }.toList()
    private val opens = Regex(
        "\\.newCall\\(|awaitCancellable\\(|HttpURLConnection|\\.openConnection\\(|\\bSocket\\(|DatagramSocket|DownloadManager")

    private fun code(file: File) = file.readLines().filterNot {
        it.trimStart().startsWith("//") || it.trimStart().startsWith("*") || it.startsWith("import") }
        .joinToString("\n")

    @Test fun everyFileThatOpensAConnectionIsListedAndNoListedOneIsGone() =
        assertEquals(OutboundRoutes.all.map { it.file }.sorted(),
        files.filter { opens.containsMatchIn(code(it)) }.map { it.nameWithoutExtension }.sorted())

    @Test fun everyWayToAModelGoesThroughTheHiding() = OutboundRoutes.all.filter {
        it.guard == OutboundRoutes.Guard.HIDDEN }.forEach { route ->
        assertTrue(route.file, "OutboundGuard." in code(files.single { it.nameWithoutExtension == route.file }))
    }

    @Test fun heCanReadEachServiceAndWhatGoesThere() = speaking("en") {
        val lines = OutboundRoutes.lines()
        assertTrue(lines.any { it.startsWith("DeepSeek: Your message") })
        assertTrue(lines.none { line -> line.any { it in '\u0600'..'\u06FF' } })
        assertEquals(lines.size, lines.distinct().size)
    }
}
