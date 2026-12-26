package org.ecangi.agent.iaaa.metacog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CausalFormSyntaxTest {
    private val plain = """{"variables":["X","Y"],"arrows":[["X","Y"]],"hidden":[],
        "probabilities":[{"event":{"Y":1},"given":{"X":0},"p":0.55},
        {"event":{"Y":1},"given":{"X":1},"p":0.39}],
        "query":{"kind":"ATE","cause":"X","outcome":"Y","comparison":"LT","threshold":0}}"""

    @Test fun repeatedKeysAreRefusedBeforePlatformParsing() {
        val duplicateQuery = plain.dropLast(1) +
            ""","query":{"kind":"ATE","cause":"X","outcome":"Y","comparison":"GT","threshold":0}}"""
        val duplicateProbability = plain.replace(""""p":0.55""", """"p":0.95,"p":0.55""")
        val duplicateEvent = plain.replace(""""event":{"Y":1}""", """"event":{"Y":0,"Y":1}""")
        for (text in listOf(duplicateQuery, duplicateProbability, duplicateEvent)) {
            assertFalse(CausalFormSyntax.accepts(text))
            assertNull(CausalForm.parse(text))
        }
    }

    @Test fun escapeKeysCannotHideDuplicatesOrBypassTheSchema() {
        val escaped = plain.replace(""""p":0.55""", """"\u0070":0.55""")
        assertFalse(CausalFormSyntax.accepts(escaped))
        assertNull(CausalForm.parse(escaped))
        assertFalse(CausalFormSyntax.accepts("""{"p":1,"\u0070":2}"""))
    }

    @Test fun deeplyNestedContainersAreRefusedBeforeJsonObject() {
        val nested = "[".repeat(6000) + "0" + "]".repeat(6000)
        val text = plain.replace(""""hidden":[]""", """"hidden":$nested""")
        assertTrue(text.length < 16_384)
        assertFalse(CausalFormSyntax.accepts(text))
        assertNull(CausalForm.parse(text))
        assertFalse(CausalFormSyntax.accepts("""{"o":{"x":{"y":{"z":{"q":0}}}}}"""))
    }

    @Test fun supportsNeededDepthAndScopesKeysToTheirOwnObjects() {
        assertTrue(CausalFormSyntax.accepts(plain))
        assertEquals("yes", CausalForm.parse(plain)?.answer())
        assertTrue(CausalFormSyntax.accepts("""{"x":[{"p":1},{"p":2}],"p":3}"""))
        assertTrue(CausalFormSyntax.accepts("""{"x":"quote: \" bracket: } slash: \\","items":[true,null,-0.5e+2]}"""))
    }

    @Test fun rejectsLenientSyntaxThatCouldHideAnObjectKey() {
        for (text in listOf("""{x:1}""", """{'x':1}""", """{"x"=1}""", """{"x":01}""",
            """{"x":1,}""", """{"x":1 /* comment */}""", """{"x":1} {"x":2}""",
            """{"x":"\q"}""", """{"x":"\u012Z"}""", """{"x":}""")) {
            assertFalse(text, CausalFormSyntax.accepts(text))
        }
    }
}
