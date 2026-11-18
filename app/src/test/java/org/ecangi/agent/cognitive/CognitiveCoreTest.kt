package org.ecangi.agent.cognitive

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.SovereignDatabase
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CognitiveCoreTest {
    @Test fun approvedMemorySurvivesDatabaseReopen() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val name = "cognitive-qa-" + System.nanoTime() + ".db"
        val first = Room.databaseBuilder(app, SovereignDatabase::class.java, name).build()
        try {
            val store = CognitiveFactRepository(first)
            val inserted = store.writeUserApproved("Preferred Voice Language", "Arabic", "ui-test-approved")
            assertTrue(inserted is FactWriteResult.Saved)
            assertEquals("Arabic", store.recallFor("voice language").single().value)
        } finally {
            first.close()
        }
        val second = Room.databaseBuilder(app, SovereignDatabase::class.java, name).build()
        try {
            val store = CognitiveFactRepository(second)
            assertEquals("Arabic", store.recallFor("voice").single().value)
            val same = store.writeUserApproved("  preferred   VOICE language ",
                "Arabic", "ui-test-approved")
            assertTrue(same is FactWriteResult.Unchanged)
            val conflict = store.writeUserApproved("preferred voice language",
                "French", "ui-test-approved")
            assertTrue(conflict is FactWriteResult.Conflict)
            assertEquals("Arabic", store.recallFor("voice").single().value)
        } finally {
            second.close()
            app.deleteDatabase(name)
        }
    }

    @Test fun invalidFactsAreRejectedBeforePersistence() {
        try {
            CognitiveFactPolicy.validate("", "value")
            fail("Should reject empty key")
        } catch (_: IllegalArgumentException) { }
        try {
            CognitiveFactPolicy.validate("key", "")
            fail("Should reject empty value")
        } catch (_: IllegalArgumentException) { }
        assertTrue(CognitiveFactPolicy.isConflict("123", "456"))
        assertFalse(CognitiveFactPolicy.isConflict(" 123 ", "123"))
        assertEquals(CognitiveFactPolicy.recordId(" Example   KEY "),
            CognitiveFactPolicy.recordId("example key"))
    }

    @Test fun evidenceContextClearlyLabelsProvenance() {
        val text = CognitiveContextFormatter.format(
            listOf(ApprovedFact("spoken language", "Arabic", "user-approved", 1)),
            listOf("Old model answer: possibly English")
        )
        assertTrue(text.contains("APPROVED USER FACTS"))
        assertTrue(text.contains("user-approved"))
        assertTrue(text.contains("HISTORICAL RETRIEVAL (unverified"))
        assertTrue(text.contains("VERIFIED only after outcome checks"))
    }
}
