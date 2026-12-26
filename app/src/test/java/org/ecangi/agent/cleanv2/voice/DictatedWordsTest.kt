package org.ecangi.agent.cleanv2.voice

import androidx.compose.runtime.saveable.SaverScope
import org.ecangi.agent.cleanv2.ChatDrafts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DictatedWordsTest {
    private fun dictated(before: String, vararg heard: String) =
        DictatedWords().apply { begin(before); heard.forEach { heard(it) } }

    @Test fun wordsHeDoesNotWantStoredAreLeftOutOfTheDraft() {
        val words = DictatedWords()
        words.begin("typed")
        words.heard("secret")
        words.heard("secret plan")
        assertEquals("typed", words.forStorage("typed secret plan", allowed = false))
        assertEquals("typed secret plan", words.forStorage("typed secret plan", allowed = true))
    }

    @Test fun typedWordsAreStoredAsBefore() {
        val words = DictatedWords()
        assertEquals("only typed", words.forStorage("only typed", allowed = false))
        words.begin("")
        words.heard("spoken")
        assertEquals("he deleted the spoken words", "typed instead", words.forStorage("typed instead", allowed = false))
    }

    @Test fun aSentMessageStartsClean() {
        val words = DictatedWords()
        words.begin("a"); words.heard("b")
        words.forget()
        assertEquals("", words.forStorage("", allowed = false))
        assertEquals("b later typed", words.forStorage("b later typed", allowed = false))
    }

    @Test fun aSecondDictationInTheSameBoxKeepsOnlyWhatWasTypedBeforeTheFirst() {
        val words = DictatedWords()
        words.begin("typed"); words.heard("one")
        words.begin("typed one"); words.heard("two")
        assertEquals("typed", words.forStorage("typed one two", allowed = false))
    }

    @Test fun anEditedSentenceIsStillDictated() {
        val words = dictated("typed", "private plan")
        listOf("typed privatz plan", "typed plan private", "typed private", "typed my prvate idea", "typed p r i v",
            "typed PRIVATE-PLAN", "plan private", "privateplan").forEach { box ->
            val stored = words.forStorage(box, allowed = false)
            assertTrue("$box -> $stored", "typed".startsWith(stored.trim()))
            assertEquals(box, words.forStorage(box, allowed = true))
        }
    }

    @Test fun everySentenceCountsAndArabicAndNumbersToo() {
        val words = dictated("اكتب:", "الخطة سرية", "الرمز ٤٨٢١", "pin 4 8 2 1")
        listOf("اكتب: الخطه سريه", "اكتب: ٤٨٢", "اكتب: سرية الخطة الرمز", "اكتب: 4821").forEach {
            assertEquals(it, "اكتب:", words.forStorage(it, allowed = false).trim())
        }
    }

    @Test fun wordsCutAndPastedBackAreStillDictated() {
        val words = dictated("typed", "private plan")
        assertEquals("", words.forStorage("", allowed = false))
        assertEquals("", words.forStorage("plan private", allowed = false))
        words.begin(""); words.heard("other")
        assertEquals("", words.forStorage("private other", allowed = false))
    }

    @Test fun wordsOfAnEarlierVersionThatHeEditedCount() {
        val words = dictated("", "meet Samir", "meet someone tomorrow")
        assertEquals("", words.forStorage("Samer", allowed = false))
    }

    @Test fun typedWordsHeErasedDoNotComeBack() {
        assertEquals("ty", dictated("typed", "secret").forStorage("ty secret", allowed = false))
    }

    @Test fun aBoxThatComesBackAfterAndroidClosedEagleStillKnowsWhatWasDictated() {
        val before = dictated("typed", "private plan")
        val saved = with(DictatedWords.box(before)) { SaverScope { true }.save("typed privatz plan") }
        val after = DictatedWords()
        val box = DictatedWords.box(after).restore(checkNotNull(saved))
        assertEquals("typed privatz plan", box)
        assertEquals("typed", after.forStorage(checkNotNull(box), allowed = false).trim())
    }

    @Test fun theDraftFileNeverHoldsAnEditedDictatedPart() {
        val words = dictated("typed", "private plan")
        val written = mutableListOf<String>()
        val drafts = ChatDrafts({ null }, { written += it }, { words.forStorage(it, allowed = false) })
        listOf("typed private plan", "typed privatz plan", "typed plan", "plan typed privatz")
            .forEach { drafts.keep("a", it) }
        assertTrue("$written", written.isNotEmpty() && written.none { "priv" in it || "plan" in it })
    }
}
