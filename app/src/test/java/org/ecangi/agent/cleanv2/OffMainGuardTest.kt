package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Screens read in the background through offMain, which returns to the main thread before state is written. */
class OffMainGuardTest {
    @Test fun screensDoNotUseAPlainBackgroundSwitch() {
        val root = listOf(File("src/main/java/org/ecangi/agent/cleanv2"), File("app/src/main/java/org/ecangi/agent/cleanv2"))
            .first { it.isDirectory }
        val found = root.walk().filter { it.extension == "kt" }.flatMap { f ->
            f.readLines().withIndex().filter { (_, l) -> Regex("""withContext\(Dispatchers\.(IO|Default)""").containsMatchIn(l) }
                .map { (i, _) -> f.name to i }
        }.filterNot { (name, i) ->
            name == "OffMain.kt" || (name == "FilePickerHelper.kt" &&
                File(root, "FilePickerHelper.kt").readLines()[i - 1].contains("suspend fun preparePrompt"))
        }.map { "${it.first}:${it.second + 1}" }.toList()
        assertEquals("use offMain { } in screens (see OffMain.kt)", emptyList<String>(), found)
    }
}
