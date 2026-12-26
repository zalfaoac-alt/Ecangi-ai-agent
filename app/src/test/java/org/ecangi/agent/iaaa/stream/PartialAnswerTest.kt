package org.ecangi.agent.iaaa.stream

import org.junit.Assert.assertEquals
import org.junit.Test

class PartialAnswerTest {
    @Test fun plainTextIsShownAsItIs() = assertEquals("Hello wor", PartialAnswer.visible("Hello wor"))

    @Test fun theAnswerFieldIsReadWhileItIsStillArriving() {
        assertEquals("", PartialAnswer.visible("{\"mode\":\"answer\",\"ans"))
        assertEquals("Hel", PartialAnswer.visible("{\"mode\":\"answer\",\"answer\":\"Hel"))
        assertEquals("Hello", PartialAnswer.visible("{\"mode\":\"answer\",\"answer\": \"Hello\",\"citations\":[]}"))
    }

    @Test fun aFenceBeforeTheObjectIsIgnored() =
        assertEquals("Hi", PartialAnswer.visible("```json\n{\"answer\":\"Hi"))

    @Test fun escapesAreDecodedAndAnIncompleteOneWaits() {
        assertEquals("a\nb \"q\" \\", PartialAnswer.visible("{\"answer\":\"a\\nb \\\"q\\\" \\\\"))
        assertEquals("x", PartialAnswer.visible("{\"answer\":\"x\\"))
        assertEquals("x", PartialAnswer.visible("{\"answer\":\"x\\u06"))
        assertEquals("xم", PartialAnswer.visible("{\"answer\":\"x\\u0645"))
    }

    @Test fun otherSimpleEscapesAreDecoded() =
        assertEquals("\t\r\b\u000C/", PartialAnswer.visible("{\"answer\":\"\\t\\r\\b\\f\\/"))

    @Test fun anEmptyReplyShowsNothing() = assertEquals("", PartialAnswer.visible("  "))

    @Test fun anOldFormatListIsNeverShownRaw() {
        assertEquals("", PartialAnswer.visible("["))
        assertEquals("", PartialAnswer.visible("[{\"text\":\"a\""))
        assertEquals("[1] is the first source", PartialAnswer.visible("[1] is the first source"))
    }

    @Test fun anAnswerThatBeginsWithCodeKeepsItsFence() {
        assertEquals("", PartialAnswer.visible("```"))
        assertEquals("```kotlin\nval a", PartialAnswer.visible("```kotlin\nval a"))
    }
}
