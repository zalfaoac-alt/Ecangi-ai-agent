package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Test

class TextSizeTest {
    @Test fun eachTapMovesToTheNextSizeAndTheLastWrapsToTheFirst() {
        assertEquals(1.0f, TextSize.next(0.9f), 0f)
        assertEquals(1.15f, TextSize.next(1.0f), 0f)
        assertEquals(1.3f, TextSize.next(1.15f), 0f)
        assertEquals(0.9f, TextSize.next(1.3f), 0f)
    }

    @Test fun anUnknownStoredSizeFallsBackToNormal() {
        assertEquals(1.0f, TextSize.valid(7.5f), 0f)
        assertEquals(1.0f, TextSize.next(2.0f), 0f)
        assertEquals(1.15f, TextSize.valid(1.15f), 0f)
    }

    @Test fun namesAndTitleFollowTheLanguage() {
        assertEquals("حجم الخط: كبير", TextSize.title("ar", 1.15f))
        assertEquals("Taille du texte: Très grand", TextSize.title("fr", 1.3f))
        assertEquals("Text size: Small", TextSize.title("en", 0.9f))
        assertEquals("Normal", TextSize.label("en", 1.0f))
    }

    @Test fun everySizeHasAnameInEveryLanguage() {
        for (lang in listOf("ar", "en", "fr")) {
            val names = TextSize.LEVELS.map { TextSize.label(lang, it) }
            assertEquals(TextSize.LEVELS.size, names.toSet().size)
        }
    }
}
