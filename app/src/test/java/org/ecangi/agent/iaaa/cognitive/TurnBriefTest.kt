package org.ecangi.agent.iaaa.cognitive

import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.junit.Assert.*
import org.junit.Test

class TurnBriefTest {
    private fun fact(slot: String, text: String, status: FactStore.Status = FactStore.Status.CONFIRMED,
        sensitive: Boolean = false) =
        FactStore.Fact("f-$slot", text, FactStore.Kind.PROFILE, 1, 1, status = status, sensitive = sensitive,
        slot = slot)

    @Test fun dialectAndLanguageAreMirrored() {
        assertEquals(TurnBrief.Register.LEBANESE, TurnBrief.register("شو أحسن تلفون هلق؟"))
        assertEquals(TurnBrief.Register.LEBANESE, TurnBrief.register("عطيني التفاصيل كلها"))
        assertEquals(TurnBrief.Register.MSA, TurnBrief.register("ما هي عاصمة فرنسا؟"))
        assertEquals(TurnBrief.Register.FRENCH, TurnBrief.register("Quelle est la capitale du Japon ?"))
        assertEquals(TurnBrief.Register.ENGLISH, TurnBrief.register("Explain DNS please"))
    }

    @Test fun theShapeHeAskedForIsRead() {
        assertTrue(TurnBrief.format("شو أحسن تلفون هلق؟ بجدول").table)
        assertTrue(TurnBrief.format("اعمللي جدول بالأسعار").table)
        // mentions a table, does not ask for one
        assertFalse(TurnBrief.format("ترجم هذا الجدول").table)
        assertEquals(3, TurnBrief.format("Explain DNS in 3 lines").maxLines)
        assertEquals(2, TurnBrief.format("اشرحلي بسطرين شو يعني VPN").maxLines)
        assertNull(TurnBrief.format("ترجم هذين السطرين الى الانكليزية").maxLines)
        assertEquals(1, TurnBrief.format("réponds en une phrase").maxSentences)
        assertEquals(50, TurnBrief.format("في 50 كلمة اكتب عن بيروت").maxWords)
        assertTrue(TurnBrief.format("لخص المقال بخمس نقاط").list)
        assertTrue(TurnBrief.format("give me the steps step by step").steps)
        assertTrue(TurnBrief.format("قلي بالتفصيل").detailed)
        assertTrue(TurnBrief.format("in short, what is it").short)
        assertFalse(TurnBrief.format("ما هي عاصمة فرنسا؟").any)
    }

    @Test fun whatHeSaysNowAgainstWhatHeConfirmedIsFlaggedNotChosen() {
        val confirmed = listOf(fact("residence", "يسكن في بيروت"))
        val c = TurnBrief.of("أنا ساكن بجونيه", confirmed).contradictions
        assertEquals(1, c.size); assertEquals("يسكن في بيروت", c.single().stored)
        assertTrue(TurnBrief.render(TurnBrief.of("أنا ساكن بجونيه", confirmed)).contains("ask which is right"))
        assertTrue(TurnBrief.of("أنا ساكن ببيروت", confirmed).contradictions.isEmpty())      // same value
        assertTrue(TurnBrief.of("أنا ساكن بجونيه", listOf(
            fact("residence", "يسكن في بيروت", sensitive = true))).contradictions.isEmpty())
        assertTrue(TurnBrief.of("أنا ساكن بجونيه", listOf(
            fact("residence", "يسكن في بيروت", FactStore.Status.PROVISIONAL))).contradictions.isEmpty())
        // a hypothetical is not a claim
        assertTrue(TurnBrief.of("لو كنت ساكن بجونيه شو بيصير؟", confirmed).contradictions.isEmpty())
    }

    @Test fun theBriefIsAddedAsOneSystemMessage() {
        val sys = TurnBrief.attach("كمّل نفس الشي بجدول", emptyList(),
            org.json.JSONArray().put(org.json.JSONObject().put("role", "system").put("content", "x")))
        assertEquals(2, sys.length())
        val text = sys.getJSONObject(1).getString("content")
        assertTrue(text.contains("Lebanese")); assertTrue(text.contains("table"));
            assertTrue(text.contains("points back"))
    }

    @Test fun contentIsNotMistakenForALimitOrAFormat() {
        for (q in listOf("c'est quoi un mot composé", "c'est quoi une ligne de commande",
            "one line of code that reverses a string",
                "Explique-moi une phrase de Victor Hugo", "ten words that start with A", "اعطيني 5 كلمات بالفرنسي",
                "make a table of contents", "in a table tennis match", "what is it?"))
            assertFalse(q, TurnBrief.format(q).any)
        assertEquals(2, TurnBrief.format("explique en deux phrases").maxSentences)
    }

    @Test fun standardArabicAndEnglishAreNotMistakenForDialectOrFrench() {
        for (q in listOf("بارك الله فيك", "خلص البحث إلى نتيجة", "طريقة قلي البطاطا")) assertEquals(q,
            TurnBrief.Register.MSA, TurnBrief.register(q))
        for (q in listOf("what is la la land about", "Explain the le mans race")) assertEquals(q,
            TurnBrief.Register.ENGLISH, TurnBrief.register(q))
        assertFalse(TurnBrief.of("what is it?").refersBack); assertFalse(TurnBrief.of("ما هذا؟").refersBack)
    }

    @Test fun theSameValueSaidDifferentlyIsNotADisagreement() {
        val confirmed = listOf(fact("residence", "يسكن في بيروت"))
        assertTrue(TurnBrief.of("أنا ساكن ببيروت هلق", confirmed).contradictions.isEmpty())
        assertTrue(TurnBrief.of("i live in beirut", confirmed).contradictions.isEmpty())   // other script: not compared
    }
}
