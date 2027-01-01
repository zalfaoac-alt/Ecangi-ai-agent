package org.ecangi.agent.iaaa.screen

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What it shows over time runs on Android: StopNoticeDeviceTest. */
class StopNoticeLineTest {
    @Test fun aPlainNoticeStaysLongEnoughToBeRead() = assertTrue(StopNoticeLine.NOTICE_MILLIS >= 10_000)

    /** The sentence promises to leave when the save has ended, in each language, so it must be tied to that. */
    @Test fun thePromiseOfTheSentenceIsMadeInEveryLanguage() {
        for (language in listOf("", "-ar", "-fr")) {
            val line = File("src/main/res/values$language/drawer_strings.xml").readLines()
                .single { "drawer_stop_finishing" in it }
            assertTrue(language, listOf("disappears when", "يختفي", "disparaît quand").any { it in line })
        }
    }
}
