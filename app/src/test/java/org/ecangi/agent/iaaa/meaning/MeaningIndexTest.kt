package org.ecangi.agent.iaaa.meaning

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MeaningIndexTest {
    @get:Rule val folder = TemporaryFolder()
    private val file get() = File(folder.root, "learnt.json")
    private val east = floatArrayOf(1f, 0f); private val north = floatArrayOf(0f, 1f)

    @Test fun aTextIsWantedOnceThenKnownAlsoAfterARestart() {
        val index = MeaningIndex(file)
        assertEquals(listOf(null, null, null), index.near(east, listOf("a", "b", " ")))
        assertEquals(2, index.waiting)
        index.learnt("a", east); index.learnt("b", north); index.save()
        val again = MeaningIndex(file)
        assertEquals(1f, again.near(east, listOf("a", "b"))[0]!!, 0.01f)
        assertEquals(0f, again.near(east, listOf("a", "b"))[1]!!, 0.01f)
        assertFalse("the memory itself is not written there", "\"a\"" in file.readText())
    }

    @Test fun whatNoStoreHoldsAnyMoreIsForgotten() {
        val index = MeaningIndex(file)
        listOf("a", "b").forEach { index.learnt(it, east) }
        index.swept(); assertEquals("without a sweep nothing goes", 2, index.size())
        index.sweep(); index.want(listOf("b", "c")); index.swept(); index.save()
        assertEquals(1, MeaningIndex(file).size()); assertEquals("c", index.next())
    }

    @Test fun aBrokenFileIsOnlyAnEmptyOne() {
        file.writeText("{broken")
        assertEquals(0, MeaningIndex(file).size())
    }

    @Test fun aByteForEachNumberKeepsTheOrder() {
        val q = MeaningModel.short(FloatArray(300) { (it % 7) - 3f })
        assertEquals(MeaningModel.SIZE, q.size)
        assertEquals(1f, MeaningIndex.dot(q, MeaningIndex.pack(q)), 0.01f)
        assertEquals(-1f, MeaningIndex.dot(q, ByteArray(3)), 0f)
    }
}
