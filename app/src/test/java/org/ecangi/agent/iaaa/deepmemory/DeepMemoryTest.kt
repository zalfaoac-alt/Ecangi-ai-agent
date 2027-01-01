package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepMemoryTest {
    private fun msg(i: Int) = org.ecangi.agent.cleanv2.components.ChatMessage(if (i % 2 == 0) "user" else "assistant",
        "m$i", 1_000L + i)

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

    @Test fun anOlderMessageThatBroughtAFileDoesNotHideTheRestOfTheConversation() {
        val all = (0 until 25).map(::msg)
        val session = org.ecangi.agent.cleanv2.ChatSession("s", "s", all, 2_000)
        val window = listOf(all[0], all[3]) + all.takeLast(10)
        assertEquals(all, DeepMemory.conversationOf(listOf(session), window))
        assertEquals("in another order it is another chat", window.reversed(),
            DeepMemory.conversationOf(listOf(session), window.reversed()))
        val strange = listOf(msg(500)) + all.takeLast(10)
        assertEquals("a message the saved chat does not have", strange,
            DeepMemory.conversationOf(listOf(session.copy(messages = strange.drop(1))), strange))
    }

    @Test fun aGrowingConversationIsSummarisedUnderOneKeyAndTheSummaryAccumulates() {
        val key = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        DeviceKey.override = { key }
        val dir = java.nio.file.Files.createTempDirectory("summaries").toFile()
        try {
            val store = SessionSummaries(java.io.File(dir, "summaries.json"))
            val all = (0 until 40).map(::msg)
            val session = org.ecangi.agent.cleanv2.ChatSession("s", "s", all, 9_000)
            val keys = mutableSetOf<String>(); var updates = 0; var covered = 0
            for (n in 10 until 38 step 2) {   // one turn = the owner's question and Eagle's reply
                val window = all.subList(n - 10, n)   // what the chat passes
                val plan = DeepMemory.summaryPlan(DeepMemory.conversationOf(listOf(session), window), "q$n", "a$n",
                    store) ?: continue
                assertTrue("covers only messages not yet summarised", plan.newer.isNotEmpty() && plan.covered > covered)
                store.put(plan.key, plan.covered, (plan.before.orEmpty() + " " + plan.newer.joinToString {
                    it.second }).trim())
                keys += plan.key; updates++; covered = plan.covered
            }
            assertEquals("one key for the whole conversation", setOf(ConversationIdentity.windowKey(all)), keys)
            assertTrue("updated every few turns, not never: $updates", updates >= 5)
            val text = store.get(ConversationIdentity.windowKey(all))!!.text
            assertTrue("the summary accumulated from the start: $text", text.startsWith("m0") && "m20" in text)
            // The old behaviour, for the record: the bare window never reached an update.
            val oldWindow = all.subList(20, 30)
            assertNull(DeepMemory.summaryPlan(oldWindow, "q", "a", SessionSummaries(java.io.File(dir, "other.json"))))
        } finally { DeviceKey.override = null; dir.deleteRecursively() }
    }

    @Test fun anUnsavedTrashedOrMismatchedWindowIsUsedAsItIs() {
        val all = (0 until 25).map(::msg)
        val window = all.subList(10, 20)
        assertEquals(window, DeepMemory.conversationOf(emptyList(), window))
        assertEquals(window, DeepMemory.conversationOf(
            listOf(org.ecangi.agent.cleanv2.ChatSession("s", "s", all, 1, trashed = true)), window))
        val gap = all.filterIndexed { i, _ -> i != 15 }   // a message of the window is missing from the saved chat
        assertEquals("the saved chat differs from the window: not trusted", window,
            DeepMemory.conversationOf(listOf(org.ecangi.agent.cleanv2.ChatSession("s", "s", gap, 1)), window))
        // on-screen copies with extra fields
        val shown = window.map { it.copy(verification = "verified", rawReply = "{}") }
        assertEquals(all.subList(0, 20), DeepMemory.conversationOf(
            listOf(org.ecangi.agent.cleanv2.ChatSession("s", "s", all, 1)), shown))
        assertEquals(emptyList<org.ecangi.agent.cleanv2.components.ChatMessage>(),
            DeepMemory.conversationOf(emptyList(), emptyList()))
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

    private fun f(id: String, text: String, kind: FactStore.Kind, slot: String = "",
        status: FactStore.Status = FactStore.Status.CONFIRMED) =
        FactStore.Fact(id, text, kind, 0, 0, status = status, sensitive = Sensitivity.isSensitive(text), slot = slot)

    @Test fun onlyTheCoreAndWhatIsRelevantIsSent() {
        val all = listOf(f("n", "الاسم: خليل", FactStore.Kind.PROFILE, "name"),
            f("h", "يسكن في زوق مصبح", FactStore.Kind.PROFILE, "residence"),
            f("w", "يعمل: شركة شحن", FactStore.Kind.PROFILE, "work"),
            f("d", "عنده سكري ويأخذ دواء", FactStore.Kind.FACT),
            f("c", "سيارته كيا سبورتاج", FactStore.Kind.FACT),
            f("s", "يسكن في جونيه", FactStore.Kind.PROFILE, status = FactStore.Status.SUPERSEDED))
        val (profile, facts) = DeepMemory.select("شو نوع سيارتي؟", all)
        // his whole confirmed card, never the superseded line
        assertEquals(listOf("n", "h", "w"), profile.map { it.id })
        assertEquals(listOf("c"), facts.map { it.id })               // health stays out unless asked
        val (p2, _) = DeepMemory.select("وين ساكن أنا؟", all)
        assertTrue(p2.any { it.id == "h" }); assertFalse(p2.any { it.id == "s" })
    }
}
