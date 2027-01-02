package org.ecangi.agent

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every build names the reference version it descends from, so that no build, report or change is of unknown origin.
 */
class EagleBaseLabelTest {
    @Test fun theBuildCarriesTheReferenceNameAndTheNumberOfChangesAfterIt() {
        assertTrue(BuildConfig.EAGLE_BASE, Regex("EAGLE-BASE-\\d+\\+\\d+").matches(BuildConfig.EAGLE_BASE))
    }

    @Test fun theLabelComesFromTheOneFileThatNamesTheReference() {
        val file = generateSequence(File("").absoluteFile) { it.parentFile }.map {
            File(it, "app/eagle-base.properties") }
            .firstOrNull { it.isFile } ?: File("eagle-base.properties")
        val lines = file.readLines().filterNot { it.startsWith("#") || it.isBlank() }.associate {
            it.substringBefore("=") to it.substringAfter("=") }
        assertEquals(BuildConfig.EAGLE_BASE, lines["base"] + "+" + lines["plus"])
    }
}
