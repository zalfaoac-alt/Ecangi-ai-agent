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

    /** STR-07, 09, 14: only the envelope's own answer is ever shown, as in the finished reply. */
    @Test fun anAnswerInsideAnotherPartIsNeverShown() {
        val nested = "{\"meta\":{\"answer\":\"hidden } note\",\"l\":[{\"answer\":\"x\"}]},\"note\":\"say " +
            "\\\"answer\\\":\\\"no\\\"\",\"answer\":\"Real\"}"
        nested.indices.forEach { end ->
            val seen = PartialAnswer.visible(nested.substring(0, end))
            assertEquals("after $end letters", true, "Real".startsWith(seen))
        }
        assertEquals("Real", PartialAnswer.visible(nested))
        assertEquals("", PartialAnswer.visible("{\"kind\":\"answer\",\"n\":1"))
        assertEquals("the last one counts, as in the finished reply", "b",
            PartialAnswer.visible("{\"answer\":\"a\",\"answer\":\"b\"}"))
    }

    @Test fun aPartialEscapedSurrogatePairWaitsForItsLowSurrogate() {
        assertEquals("A", PartialAnswer.visible("{\"answer\":\"A\\ud83d"))
        assertEquals("A", PartialAnswer.visible("{\"answer\":\"A\\ud83d\\ude"))
        assertEquals("A😀", PartialAnswer.visible("{\"answer\":\"A\\ud83d\\ude00"))
    }

    @Test fun whitespaceAfterJsonFenceNeverFlashesTheEnvelopeMarker() {
        assertEquals("", PartialAnswer.visible("```json\n"))
        assertEquals("", PartialAnswer.visible("```json\r\n  "))
        assertEquals("Visible", PartialAnswer.visible("```json\n{\"answer\":\"Visible"))
    }
}
