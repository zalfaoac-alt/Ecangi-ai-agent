package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The behaviour itself is proven on the phone (MainScopeDeviceTest); here no screen may go back to the scope without
 * a thread. */
class MainScopeTest {
    private val screens = File("src/main/java").walkTopDown().filter {
        it.extension == "kt" && it.name != "MainScope.kt" }
        .map { it.name to it.readText() }.filter { "@Composable" in it.second }.toList()

    @Test fun everyScreenScopeNamesTheMainThread() {
        assertTrue(screens.count { "rememberMainScope()" in it.second } > 20)
        assertEquals(emptyList<String>(), screens.filter { "rememberCoroutineScope" in it.second }.map { it.first })
    }

    @Test fun anEffectThatWorksInTheBackgroundComesBackToTheMainThread() {
        val direct = Regex("""(?:LaunchedEffect|produceState)[^{]*\{\s*(?:\w+ = )?withContext\(Dispatchers\.(?:IO|Default)""")
        assertEquals(emptyList<String>(), screens.filter { direct.containsMatchIn(it.second) }.map { it.first })
    }
}
