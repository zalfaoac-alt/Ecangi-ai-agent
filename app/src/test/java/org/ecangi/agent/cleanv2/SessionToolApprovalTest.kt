package org.ecangi.agent.cleanv2

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.SaveToFileNativeTool
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SessionToolApprovalTest {
    @Test fun approveEnablesOnlyRequestedSave() { runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val gate = SessionToolApproval()
        val filename = "approved-${System.nanoTime()}.txt"
        val args = JSONObject().put("filename", filename).put("content", "approved content")
        val decision = async { gate.approved(NativeToolCall("id-1", "save_to_file", args.toString()), args) }
        while (gate.pending.value == null) yield()
        assertEquals(filename, gate.pending.value?.filename)
        gate.decide("wrong-id", true)
        assertFalse(decision.isCompleted)
        gate.decide("id-1", true)
        assertTrue(decision.await())
        val result = JSONObject(SaveToFileNativeTool(app).execute(args))
        assertTrue(result.getBoolean("saved"))
        val file = File(app.filesDir, "agent_outputs/$filename")
        assertEquals("approved content", file.readText())
        file.delete()
    } }

    @Test fun denyPreventsSave() { runBlocking {
        val gate = SessionToolApproval()
        val args = JSONObject().put("filename", "denied.txt").put("content", "secret")
        val decision = async { gate.approved(NativeToolCall("id-2", "save_to_file", args.toString()), args) }
        while (gate.pending.value == null) yield()
        gate.decide("id-2", false)
        assertFalse(decision.await())
        assertFalse(gate.approved(NativeToolCall("id-3", "other_tool", "{}"), JSONObject()))
    } }
}
