package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Retrieval benchmark across Arabic, Lebanese, English and French: for each question the expected memory line must
 * be ranked first among 12 lines. Hit@1 for BM25 alone and for the hybrid is printed; the hybrid must not be worse.
 */
class HybridRetrieverTest {
    private val memory = listOf(
        "يسكن في زوق مصبح – كسروان", "يعمل: شركة شحن ولوجستيك", "سيارته كيا سبورتاج 2016", "الاسم: خليل",
        "ابني: كريم", "Likes hiking on weekends", "Works: logistics coordinator", "Habite à Jounieh l'été",
        "يحب القهوة بلا سكر", "موعد السفارة يوم الخميس", "هاتفه Realme C67",
        "Allergic reaction to penicillin noted by owner")
    private val questions = listOf(
        "وين ساكن أنا؟" to 0, "شو شغلي؟" to 1, "شو نوع سيارتي؟" to 2, "سيارتي شو؟" to 2, "what is my job" to 6,
        "do I like hiking" to 5, "où est-ce que j'habite en été ?" to 7, "كيف بحب قهوتي" to 8,
        "إيمتى موعد السفارة" to 9,
        "شو تلفوني" to 10, "my phone model" to 10)

    @Test fun benchmark() {
        val bm25 = questions.count { (q, want) -> TextIndex.rank(q, memory, 1).firstOrNull()?.first == want }
        val hybrid = questions.count { (q, want) -> HybridRetriever.rank(q, memory, 1).firstOrNull() == want }
        println("Retrieval hit@1: BM25=$bm25/${questions.size}, hybrid=$hybrid/${questions.size}")
        assertTrue(hybrid >= bm25)
        assertTrue(hybrid >= questions.size - 3)
    }

    @Test fun unrelatedQuestionsBringNoMemory() {
        assertTrue(HybridRetriever.rank("ما هو سعر صرف اليورو", memory, 5).isEmpty())
    }

    /** Dot M6-28, 30: the floor itself counts as near, and as many come back as were asked for. */
    @Test fun theFloorBelongsToWhatIsNear() {
        try {
            HybridRetriever.near = HybridRetriever.Near { _, docs -> docs.map { if (it == "at") 0.22f else
                if (it == "under") 0.219f else null } }
            assertEquals(listOf(1), HybridRetriever.meant("q", listOf("under", "at", "new")))
        } finally { HybridRetriever.near = null }
        assertEquals(listOf(0, 1), HybridRetriever.joined(listOf(listOf(0, 1, 2)), 2))
    }
}
