package org.ecangi.agent.cleanv2.components

import java.io.File
import org.ecangi.agent.iaaa.notice.NoticePlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticePlacesTest {
    private fun source(path: String) = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "src/main/java/org/ecangi/agent/$path") }.first { it.isFile }.readText()

    /** A notice opened from a locked phone must not show his things past the app lock. */
    @Test fun placesAreComposedOnlyWhileTheAppLockIsOpen() {
        val screen = source("cleanv2/CleanChatActivity.kt")
        assertEquals(1, Regex("noticePlaces\\(\\)").findAll(screen).count())
        assertTrue(screen.contains("if (predictiveReview.unlocked) noticePlaces()"))
    }

    @Test fun everyPlaceHasItsBranch() {
        val places = source("cleanv2/components/NoticePlaces.kt").substringAfter("internal fun noticePlaces()")
        NoticePlace.entries.forEach { assertTrue(it.name, places.contains("NoticePlace." + it.name)) }
    }
}
