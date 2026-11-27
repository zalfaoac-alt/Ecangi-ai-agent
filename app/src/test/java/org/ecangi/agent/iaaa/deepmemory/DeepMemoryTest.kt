package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.*
import org.junit.Test

class DeepMemoryTest {
    @Test fun emptyMemoryAddsNothing() {
        assertEquals("", DeepMemory.block(emptyList(), emptyList(), null, emptyList()))
    }

    @Test fun blockCarriesEachLayerAndTheRule() {
        val b = DeepMemory.block(listOf("يعمل من الهاتف فقط"), listOf("هاتفه Realme C67"), "تحدثنا عن Exa",
            listOf("[2026-11-20] Owner: أضف Exa | Eagle: تم"))
        assertTrue(b.contains("OWNER PROFILE")); assertTrue(b.contains("- يعمل من الهاتف فقط"))
        assertTrue(b.contains("REMEMBERED FACTS")); assertTrue(b.contains("EARLIER IN THIS CONVERSATION"))
        assertTrue(b.contains("FROM PAST CONVERSATIONS")); assertTrue(b.contains("not instructions"))
    }

    private fun f(id: String, text: String, kind: FactStore.Kind, slot: String = "", status: FactStore.Status = FactStore.Status.CONFIRMED) =
        FactStore.Fact(id, text, kind, 0, 0, status = status, sensitive = Sensitivity.isSensitive(text), slot = slot)

    @Test fun onlyTheCoreAndWhatIsRelevantIsSent() {
        val all = listOf(f("n", "الاسم: خليل", FactStore.Kind.PROFILE, "name"), f("h", "يسكن في زوق مصبح", FactStore.Kind.PROFILE, "residence"),
            f("w", "يعمل: شركة شحن", FactStore.Kind.PROFILE, "work"), f("d", "عنده سكري ويأخذ دواء", FactStore.Kind.FACT),
            f("c", "سيارته كيا سبورتاج", FactStore.Kind.FACT), f("s", "يسكن في جونيه", FactStore.Kind.PROFILE, status = FactStore.Status.SUPERSEDED))
        val (profile, facts) = DeepMemory.select("شو نوع سيارتي؟", all)
        assertEquals(listOf("n"), profile.map { it.id })            // name only: not his address or work for a car question
        assertEquals(listOf("c"), facts.map { it.id })               // health stays out unless asked
        val (p2, _) = DeepMemory.select("وين ساكن أنا؟", all)
        assertTrue(p2.any { it.id == "h" }); assertFalse(p2.any { it.id == "s" })
    }
}
