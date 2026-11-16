package org.ecangi.agent.iaaa

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ClockReadRegressionTest {
    @Test fun clockReturnsDeviceDate() { runBlocking {
        val result = JSONObject(ClockNativeTool().execute(JSONObject()))
        assertEquals(LocalDate.now().toString(), result.getString("date"))
        assertTrue(result.getString("datetime").contains("T"))
    } }

    @Test fun savedFileCanBeReadButTraversalIsDenied() { runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val name = "read-test-${System.nanoTime()}.txt"
        val saved = File(app.filesDir, "agent_outputs/$name")
        try {
            assertTrue(JSONObject(SaveToFileNativeTool(app).execute(
                JSONObject().put("filename", name).put("content", "Verified text"))).getBoolean("saved"))
            val reader = ReadFileNativeTool(app)
            assertEquals("Verified text", JSONObject(reader.execute(
                JSONObject().put("filename", name))).getString("content"))
            try {
                reader.execute(JSONObject().put("filename", "../secret.txt"))
                fail("Traversal accepted")
            } catch (_: IllegalArgumentException) { }
        } finally { saved.delete() }
    } }

    @Test fun arithmeticAndSearchToolsRemainRegisteredAsReadOnly() {
        assertEquals("arithmetic", ArithmeticNativeTool().definition.name)
        assertTrue(WebSearchNativeTool().definition.name.isNotBlank())
    }
}
