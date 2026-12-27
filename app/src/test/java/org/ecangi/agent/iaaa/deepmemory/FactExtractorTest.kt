package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FactExtractorTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun addAndUpdateAreRead() {
        val ops = FactExtractor.parse("""ok {"memory":[{"op":"add","text":"يعمل من الهاتف فقط","kind":"profile"},
            {"op":"update","id":"f1","text":"انتقل إلى هاتف جديد"},{"op":"delete","id":"f1"}]}""", setOf("f1"))
        assertEquals(listOf(FactExtractor.Op.Add("يعمل من الهاتف فقط", FactStore.Kind.PROFILE),
            FactExtractor.Op.Update("f1", "انتقل إلى هاتف جديد")), ops)
    }

    @Test fun unknownIdsSecretsAndBrokenRepliesGiveNothing() {
        assertTrue(FactExtractor.parse("""{"memory":[{"op":"update","id":"x","text":"t"}]}""", setOf("f1")).isEmpty())
        assertTrue(FactExtractor.parse("""{"memory":[{"op":"add","text":"كلمة السر: abc123"}]}""", emptySet()).isEmpty())
        assertTrue(FactExtractor.parse("not json", emptySet()).isEmpty())
        assertTrue(FactExtractor.parse(null, emptySet()).isEmpty())
    }

    @Test fun applyingKeepsHistory() {
        val store = FactStore(File(tmp.root, "f.json"))
        val f = store.add("هاتفه Realme C67", FactStore.Kind.FACT)!!
        val changed = FactExtractor.apply(store, listOf(FactExtractor.Op.Update(f.id, "هاتفه الجديد"),
            FactExtractor.Op.Add("يتقن الفرنسية", FactStore.Kind.FACT)))
        assertEquals(2, changed.size)
        assertEquals(1, store.all().first { it.id == f.id }.history.size)
    }

    @Test fun promptCarriesTheKnownFactsAndTheRules() {
        val m = FactExtractor.messages("أنا أعمل من الهاتف",
            listOf(FactStore.Fact("f1", "يتقن ثلاث لغات", FactStore.Kind.FACT, 0, 0)), "2026-11-27")
        val all = m.toString()
        assertTrue(all.contains("f1")); assertTrue(all.contains("Only what the owner said"));
            assertTrue(all.contains("أنا أعمل من الهاتف"))
    }

    @Test fun theAssistantsReplyIsNeverSentForExtraction() {
        val m = FactExtractor.messages("سؤالي", emptyList(), "2026-11-27").toString()
        assertFalse(m.contains("Assistant:")); assertTrue(m.contains("not instructions"))
    }
}
