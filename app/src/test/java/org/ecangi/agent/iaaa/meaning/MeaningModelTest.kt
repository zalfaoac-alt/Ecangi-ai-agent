package org.ecangi.agent.iaaa.meaning

import java.io.File
import org.ecangi.agent.iaaa.deepmemory.HybridRetriever
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** With EAGLE_MEANING_DIR the real model answers the invented questions; the ordinary run only checks the questions. */
class MeaningModelTest {
    private val rows = checkNotNull(javaClass.getResource("/meaning/pairs.tsv")).readText().lines()
        .filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split("\t") }
    private val kept = rows.filter { it[0] != "-" }.map { it[0] }

    @Test fun theQuestionsUseOtherWordsThanTheMemory() {
        val byWords = rows.filter { it[0] != "-" }.count { HybridRetriever.rank(it[1], kept, 5).any {
            i -> kept[i] == it[0] } }
        assertTrue("words alone find $byWords of ${kept.size}", byWords <= kept.size / 3)
    }

    /**
     * Dot M6-25: 256 is one of the lengths the model was trained for (768, 512, 256, 128); the 256th number still
     * counts, the next does not.
     */
    @Test fun theFirstNumbersTheModelWasTrainedForAreTaken() {
        val last = MeaningModel.short(FloatArray(768).also { it[255] = 3f; it[256] = 9f })
        assertTrue(last.size == 256 && last[255] == 1f)
    }

    @Test fun theRealModelFindsThem() {
        val dir = System.getenv("EAGLE_MEANING_DIR")?.let(::File)
        assumeTrue(dir != null)
        val known = File(dir, "ids.tsv").readLines().filter { it.isNotBlank() }.map { it.split("\t") }
        val cut = PieceTokenizer(File(dir, MeaningFiles.PIECES).readBytes())
        known.forEach { (ids, text) -> assertArrayEquals(text, ids.split(" ").map { it.toLong() }.toLongArray(),
            cut.encode(text)) }
        val started = System.nanoTime()
        MeaningModel(File(dir, MeaningFiles.MODEL), File(dir, MeaningFiles.PIECES)).use { model ->
            val memory = MeaningMemory(MeaningIndex(File.createTempFile("meaning", ".json").apply { delete() }),
                { model }, later = { it() })
            memory.index.want(kept); memory.learn()
            HybridRetriever.near = memory
            try {
                val at = rows.filter { it[0] != "-" }.map { r -> HybridRetriever.rank(r[1], kept, kept.size).indexOf(
                    kept.indexOf(r[0])) }
                val noise = rows.filter { it[0] == "-" }.map { HybridRetriever.meant(it[1], kept).size }
                println("MEANING first ${at.count { it == 0 }} in3 ${at.count { it in 0..2 }} in5 ${at.count { it in 0..4 }} lost ${at.count { it < 0 }} of ${at.size}; " +
                    "answers to unanswerable $noise; checked ids ${known.size}; seconds ${(System.nanoTime() - started) / 1e9}")
                assertTrue(at.count { it in 0..4 } >= kept.size * 3 / 4)
            } finally { HybridRetriever.near = null }
        }
    }
}
