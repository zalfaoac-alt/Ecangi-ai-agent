package org.ecangi.agent.iaaa.meaning

import java.io.File
import org.ecangi.agent.iaaa.deepmemory.HybridRetriever
import org.ecangi.agent.iaaa.library.LibraryRow
import org.ecangi.agent.iaaa.library.ResearchLibrary
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MeaningMemoryTest {
    @get:Rule val folder = TemporaryFolder()
    private var now = 1_000_000L
    private var opened = 0; private var closed = 0; private var broken = false
    private val waiting = ArrayDeque<() -> Unit>()

    /** Money lies to the east, everything else to the north. */
    private val model = object : Meaning {
        override fun of(text: String, question: Boolean): FloatArray {
            if (broken) throw UnsatisfiedLinkError("no library here")
            return if (Regex("راتب|دخل").containsMatchIn(text)) floatArrayOf(1f, 0f) else floatArrayOf(0f, 1f)
        }
        override fun close() { closed++ }
    }
    private fun memory(main: Boolean = false, has: Boolean = true) = MeaningMemory(
        MeaningIndex(File(folder.root, "l.json")),
        { opened++; if (has) model else null }, { main }, { now }, { waiting += it })
    private fun learnAll() { while (waiting.isNotEmpty()) waiting.removeFirst()() }
    private val docs = listOf("كلبنا اسمه ركس", "راتبي 1400 دولار")

    @After fun off() { HybridRetriever.near = null }

    @Test fun otherWordsForTheSameThingAreFoundOnceLearnt() {
        val ask = "كم دخلي الشهري؟"
        assertEquals(emptyList<Int>(), HybridRetriever.rank(ask, docs, 3))
        HybridRetriever.near = memory()
        assertEquals("not learnt yet: words alone", emptyList<Int>(), HybridRetriever.rank(ask, docs, 3))
        learnAll()
        assertEquals(listOf(1), HybridRetriever.rank(ask, docs, 3))
        assertEquals(1, opened)
    }

    @Test fun withoutTheModelOrOnTheScreenThreadWordsAnswerAlone() {
        HybridRetriever.near = memory(has = false)
        assertEquals(listOf(0), HybridRetriever.rank("اسم كلبنا", docs, 3))
        assertNull(memory(main = true).scores("x", docs))
        assertTrue(waiting.isEmpty())
    }

    @Test fun aPhoneThatCannotHoldItIsNotAskedAgainAtOnce() {
        broken = true
        val m = memory()
        assertNull(m.scores("راتبي", docs)); assertNull(m.scores("راتبي", docs))
        assertEquals(1, opened)
        broken = false; now += 11 * 60_000L
        assertNotNull(m.scores("راتبي", docs))
    }

    @Test fun itLeavesTheMemoryOfThePhoneWhenIdle() {
        val m = memory(); m.scores("راتبي", docs)
        m.rest(); assertEquals(0, closed)
        now += 6 * 60_000L; m.rest(); assertEquals(1, closed)
    }

    @Test fun learningStopsWhenItIsTold() {
        val m = memory(); m.index.want(List(5) { "t$it" })
        var left = 2
        assertEquals(2, m.learn { left-- > 0 }); assertEquals(3, m.index.waiting)
    }

    @Test fun aResearchOnTheSameSubjectIsFoundInTheLibrary() {
        val row = LibraryRow("a", 1, "متوسط الدخل في لبنان", "خلاصة", true, "", "", false, 1, 1)
        val m = memory(); HybridRetriever.near = m
        m.index.want(ResearchLibrary.texts(listOf(row))); m.learn()
        assertEquals(listOf(0), HybridRetriever.meant("راتبي", ResearchLibrary.texts(listOf(row))))
    }

    /** Dot D6-12: what stands at the end of a long text is found too. */
    @Test fun aLongTextIsLearntToItsEnd() {
        val long = "كلبنا يحب المشي في الحديقة كل صباح. ".repeat(80) + "راتبي 1400 دولار."
        val m = memory(); HybridRetriever.near = m
        m.index.want(listOf(long)); m.learn()
        assertEquals(1f, m.scores("كم دخلي؟", listOf(long))!!.single()!!, 0.01f)
        val again = MeaningIndex(File(folder.root, "l.json"))
        assertEquals("also after a restart", 1f, again.near(floatArrayOf(1f, 0f), listOf(long)).single()!!, 0.01f)
    }

    /** Dot D6-13: switched off in the middle of its learning it writes nothing more and helps with nothing. */
    @Test fun switchedOffItLeavesNothingBehind() {
        val m = memory(); m.index.want(List(60) { "t$it" })
        var left = 55
        m.learn {
            if (left-- == 0) m.end()
            true
        }
        val file = File(folder.root, "l.json"); file.delete(); File(file.path + ".prev").delete()
        m.index.learnt("late", floatArrayOf(1f, 0f)); m.index.save()
        assertFalse(file.exists())
        assertNull(m.scores("راتبي", docs))
        assertEquals(0, m.index.waiting); assertEquals(1, closed)
    }
}
