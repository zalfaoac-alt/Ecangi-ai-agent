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

/** Fake model transport, real Room and retrieval pipeline. Not a live Gemini API test. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SemanticRetrievalIntegrationTest {
    private val mockEmbedding = SemanticEmbeddingSource { source, role ->
        FloatArray(768).also {
            if (role == "RETRIEVAL_QUERY" || source.contains("preferred color")) it[0] = 1f
            else it[1] = 1f
        }
    }

    @Test fun approvedFactsIndexReopenAndRank() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val name = "semantic-integration-" + System.nanoTime() + ".db"
        SemanticCloudConsent.setEnabled(app, true)
        val first = Room.databaseBuilder(app, SovereignDatabase::class.java, name).build()
        try {
            val facts = CognitiveFactRepository(first)
            assertTrue(facts.writeUserApproved("preferred color", "blue",
                "explicit-approval") is FactWriteResult.Saved)
            assertTrue(facts.writeUserApproved("orchard crop", "cherries",
                "explicit-approval") is FactWriteResult.Saved)
            val index = GeminiSemanticMemory(app, first, mockEmbedding)
            assertEquals("VECTOR_INDEXED_AND_READ_BACK", index.indexApprovedFact("preferred color"))
            assertEquals("VECTOR_INDEXED_AND_READ_BACK", index.indexApprovedFact("orchard crop"))
            assertEquals("ALREADY_INDEXED", index.indexApprovedFact("preferred color"))
        } finally { first.close() }
        val reopened = Room.databaseBuilder(app, SovereignDatabase::class.java, name).build()
        try {
            val actual = GeminiSemanticMemory(app, reopened, mockEmbedding)
                .recall("What is my preference?", limit = 2)
            assertEquals(2, actual.size)
            assertEquals("preferred color", actual.first().key)
            assertEquals("blue", actual.first().value)
        } finally {
            reopened.close()
            app.deleteDatabase(name)
            SemanticCloudConsent.setEnabled(app, false)
        }
    }

    @Test fun malformedVectorsNeverEnterStorage() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val name = "semantic-invalid-" + System.nanoTime() + ".db"
        val db = Room.databaseBuilder(app, SovereignDatabase::class.java, name).build()
        SemanticCloudConsent.setEnabled(app, true)
        try {
            CognitiveFactRepository(db).writeUserApproved("verified label", "yes",
                "explicit-approval")
            val malformed = GeminiSemanticMemory(app, db,
                SemanticEmbeddingSource { _, _ -> floatArrayOf(42f) })
            try {
                malformed.indexApprovedFact("verified label")
                fail("Wrong-dimension embedding must be rejected")
            } catch (_: IllegalStateException) { }
            assertNull(db.dao().semanticVector(CognitiveFactPolicy.recordId("verified label")))
        } finally {
            db.close()
            app.deleteDatabase(name)
            SemanticCloudConsent.setEnabled(app, false)
        }
    }
}
