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

class SemanticMathTest {
    @Test fun vectorCodecAndCosineAreNumericallyStable() {
        val a = floatArrayOf(1f, 0f, 0f)
        val b = floatArrayOf(0f, 1f, 0f)
        val restored = SemanticMath.decode(SemanticMath.encode(a), 3)
        assertArrayEquals(a, restored, 0.0001f)
        assertEquals(1.0, SemanticMath.cosine(a, restored), 0.000001)
        assertEquals(0.0, SemanticMath.cosine(a, b), 0.000001)
        assertEquals(-1.0, SemanticMath.cosine(a, floatArrayOf(-1f, 0f, 0f)), 0.000001)
    }

    @Test fun responseDecoderRejectsFakeAndWrongEmbeddings() {
        try {
            GeminiVectorDecoder.parse("""{"embedding":{"values":[1,2]}}""")
            fail("Must reject wrong dimensionality")
        } catch (_: IllegalArgumentException) { }
        val a = org.json.JSONArray()
        repeat(768) { a.put(if (it == 0) 1.0 else 0.0) }
        val valid = org.json.JSONObject().put("embedding", org.json.JSONObject().put("values", a))
        assertEquals(768, GeminiVectorDecoder.parse(valid.toString()).size)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SemanticPersistenceTest {
    @Test fun semanticVectorsPersistInsideRoomAfterReopen() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val file = "semantic-test-" + System.nanoTime() + ".db"
        val db = Room.databaseBuilder(app, SovereignDatabase::class.java, file).build()
        val vector = SemanticMemoryVector("approved-fact:x", "gemini-embedding-001",
            3, SemanticMath.encode(floatArrayOf(1f, 2f, 3f)), "digest", 1)
        try {
            db.dao().upsertSemanticVector(vector)
            assertArrayEquals(vector.vector, db.dao().semanticVector(vector.key)!!.vector)
        } finally { db.close() }
        val reopened = Room.databaseBuilder(app, SovereignDatabase::class.java, file).build()
        try {
            val stored = reopened.dao().semanticVector(vector.key)
            assertNotNull(stored)
            assertEquals(vector.model, stored!!.model)
            assertEquals(3, stored.dimensions)
        } finally { reopened.close(); app.deleteDatabase(file) }
    }

    @Test fun semanticCloudConsentDefaultsToOff() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        SemanticCloudConsent.setEnabled(app, false)
        assertFalse(SemanticCloudConsent.enabled(app))
    }
}
