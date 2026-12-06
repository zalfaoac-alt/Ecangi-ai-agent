package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.*
import org.junit.Test

class DeepMemoryTest {
    private fun msg(i: Int) = org.ecangi.agent.cleanv2.components.ChatMessage(if (i % 2 == 0) "user" else "assistant", "m$i", 1_000L + i)

    @Test fun theWholeSavedConversationIsFoundFromTheTenMessageWindowWithOneStableKey() {
        val all = (0 until 25).map(::msg)
        val session = org.ecangi.agent.cleanv2.ChatSession("s", "s", all, 2_000)
        val other = org.ecangi.agent.cleanv2.ChatSession("o", "o", (100 until 110).map(::msg), 3_000)
        for (end in listOf(12, 18, 24)) {
            val window = all.subList(end - 9, end + 1)   // what the chat passes: its last 10 messages
            val conversation = DeepMemory.conversationOf(listOf(other, session), window)
            assertEquals("turn ending at $end", all.subList(0, end + 1), conversation)
            assertEquals("one key for the whole conversation", all.first().timestamp, conversation.first().timestamp)
        }
    }

    @Test fun anUnsavedTrashedOrMismatchedWindowIsUsedAsItIs() {
        val all = (0 until 25).map(::msg)
        val window = all.subList(10, 20)
        assertEquals(window, DeepMemory.conversationOf(emptyList(), window))
        assertEquals(window, DeepMemory.conversationOf(listOf(org.ecangi.agent.cleanv2.ChatSession("s", "s", all, 1, trashed = true)), window))
        val gap = all.filterIndexed { i, _ -> i != 15 }   // a message of the window is missing from the saved chat
        assertEquals("the saved chat differs from the window: not trusted", window,
            DeepMemory.conversationOf(listOf(org.ecangi.agent.cleanv2.ChatSession("s", "s", gap, 1)), window))
        val shown = window.map { it.copy(verification = "verified", rawReply = "{}") }   // on-screen copies with extra fields
        assertEquals(all.subList(0, 20), DeepMemory.conversationOf(listOf(org.ecangi.agent.cleanv2.ChatSession("s", "s", all, 1)), shown))
        assertEquals(emptyList<org.ecangi.agent.cleanv2.components.ChatMessage>(), DeepMemory.conversationOf(emptyList(), emptyList()))
    }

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
        assertEquals(listOf("n", "h", "w"), profile.map { it.id })  // his whole confirmed card, never the superseded line
        assertEquals(listOf("c"), facts.map { it.id })               // health stays out unless asked
        val (p2, _) = DeepMemory.select("وين ساكن أنا؟", all)
        assertTrue(p2.any { it.id == "h" }); assertFalse(p2.any { it.id == "s" })
    }
}
