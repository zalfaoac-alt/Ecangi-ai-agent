package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RecoveryScreenTest {
    private val entry = Regex("<string name=\"([^\"]+)\">(.*?)</string>")
    private fun texts(folder: String): Map<String, String> =
        entry.findAll(File("src/main/res/$folder/recovery_strings.xml").readText())
            .associate { it.groupValues[1] to it.groupValues[2] }

    @Test fun theThreeLanguagesSayTheSameThings() {
        val english = texts("values")
        assertTrue(english.size > 50)
        listOf("values-ar", "values-fr").map(::texts).forEach { other ->
            assertEquals(english.keys, other.keys)
            english.forEach { (name, text) -> assertEquals(name, "%1\$s" in text, "%1\$s" in other.getValue(name)) }
        }
    }
}
