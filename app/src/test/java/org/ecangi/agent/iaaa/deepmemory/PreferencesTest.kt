package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.deepmemory.FactStore.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PreferencesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val store by lazy { FactStore(File(tmp.root, "f.json")) }

    @Test fun hisWordReplacesHisEarlierWordAndKeepsItsHistory() {
        Preferences.said(store, "answer length", "أريد الجواب طويلاً")
        val now = Preferences.said(store, "Answer-Length", "أريد الجواب قصيراً")!!
        assertEquals(Status.CONFIRMED, now.status); assertEquals(1, now.history.size)
        assertEquals(1, store.profile().count(Preferences::isOne))
        assertEquals("answer_length", Preferences.subject(now))
        assertNull("a guess never touches it", Preferences.noticed(store, "answer length", "يحب التفصيل"))
    }

    @Test fun aNoticedOneIsAppliedOnEveryTurnAndMarked() {
        Preferences.noticed(store, "tables", "يحب الجداول"); Preferences.noticed(store, "tables", "يحب الجداول القصيرة")
        assertEquals(Status.PROVISIONAL, store.profile().single().status)
        val text = DeepMemory.compose("كيف الطقس", store.all() , emptyList(), null, emptyList(), null,
            KnowledgeAuthority.Health()).second
        assertTrue(text, text.contains("HOW HE LIKES YOU TO WORK"))
        assertTrue(text, text.contains("يحب الجداول القصيرة")); assertTrue(text.contains("unverified"))
    }

    @Test fun whatHeDeletedIsNotNoticedAgainAndASubjectIsNeeded() {
        val f = Preferences.noticed(store, "tables", "يحب الجداول")!!
        store.trash(f.id)
        assertNull(Preferences.noticed(store, "tables", "يحب الجداول")); assertNull(Preferences.said(store, " - ", "x"))
    }
}
