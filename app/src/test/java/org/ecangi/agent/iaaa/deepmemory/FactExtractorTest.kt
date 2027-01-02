package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test fun hisWholeSentenceIsKeptAtOnceAndAPartOfOneOnlyWaits() {
        val said = "مرحبا. انتقلت إلى طرابلس. لو اشتريت سيارة لارتحت. هل أبيع البيت؟"
        fun add(words: String) = FactExtractor.apply(FactStore(File(tmp.root, "f${words.hashCode()}.json")),
            listOf(FactExtractor.Op.Add("نصّ العقل", FactStore.Kind.FACT, words)), said = said).singleOrNull()
        add("انتقلت إلى طرابلس")!!.let { assertEquals("انتقلت إلى طرابلس.", it.text)
            assertEquals(FactStore.Status.CONFIRMED, it.status) }
        add("اشتريت سيارة")!!.let { assertEquals("نصّ العقل", it.text)
            assertEquals(FactStore.Status.PROVISIONAL, it.status) }
        assertEquals(FactStore.Status.PROVISIONAL, add("هل أبيع البيت؟")!!.status)
        assertNull("words from a page are not his", add("أحب هذا المتجر")); assertNull(add(""))
    }

    @Test fun aPreferenceGoesToItsSubject() {
        val ops = FactExtractor.parse("""{"memory":[{"op":"add","text":"يريد المصادر","kind":"preference","about":"sources","his_words":"أعطني المصادر دائماً"}]}""", emptySet())
        val store = FactStore(File(tmp.root, "p.json"))
        val f = FactExtractor.apply(store, ops, said = "أعطني المصادر دائماً").single()
        assertEquals("pref:sources", f.slot); assertEquals("أعطني المصادر دائماً", f.text)
        assertEquals(FactStore.Status.CONFIRMED, f.status)
    }

    /** GPT, phase 3: the end of a long message is read like its beginning. */
    @Test fun aLongMessageIsReadToItsEnd() {
        val long = (1..900).joinToString(" ") { "Sentence number $it says something." } + " The flight is on 12 May."
        val parts = FactExtractor.parts(long)
        assertTrue(parts.size > 1)
        assertEquals("nothing is lost", long.filterNot { it.isWhitespace() }, parts.joinToString("")
            .filterNot { it.isWhitespace() })
        assertTrue(parts.dropLast(1).all { it.endsWith(".") })
        assertTrue("12 May" in FactExtractor.messages(parts.last(), emptyList(), "2027-01-01").toString())
        assertEquals(listOf("no, Tuesday"), FactExtractor.parts(" no, Tuesday "))
        assertEquals(emptyList<String>(), FactExtractor.parts("  "))
        assertEquals(15_000, FactExtractor.parts("x".repeat(15_000)).sumOf { it.length })
    }

    /** Dot D7-09: what stands in two parts of a long message is still one thing. */
    @Test fun eachPartKnowsWhereTheOneBeforeItEnded() {
        val long = "We spoke about many things. ".repeat(210) + "My sister Rana moves to Paris in May. " +
            "She wants me to visit her there. ".repeat(20)
        val parts = FactExtractor.parts(long)
        val linked = FactExtractor.linked(long)
        assertEquals(parts.size, linked.size)
        assertEquals(parts.first(), linked.first())
        assertTrue("My sister Rana" in parts.first() && "My sister Rana" !in parts.last())
        assertTrue("My sister Rana" in linked.last() && linked.last().endsWith(parts.last()))
        assertEquals(listOf("no, Tuesday"), FactExtractor.linked("no, Tuesday"))
    }
}
