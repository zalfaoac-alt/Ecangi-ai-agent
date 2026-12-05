package org.ecangi.agent.e2e

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.SaveToFileNativeTool
import org.ecangi.agent.iaaa.execution.StepVerifier
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.file.Files

@RunWith(AndroidJUnit4::class)
class FileWriteProofAcceptanceTest {
    @Test fun aRealWrittenTextFileProvesOnlyTheMatchingPlan() = runBlocking {
        val device = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(device.cacheDir.toPath(), "eagle-file-proof").toFile()
        val isolated = object : ContextWrapper(device) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir() = root
        }
        try {
            val requested = JSONObject().put("filename", "test.txt").put("content", "Eagle اختبار")
            val outcome = SaveToFileNativeTool(isolated).execute(requested)
            assertEquals("Eagle اختبار", root.resolve("agent_outputs/test.txt").readText(Charsets.UTF_8))
            assertTrue(StepVerifier.verify("save_to_file", true, outcome, requested).verified)
            requested.put("filename", "different.txt")
            assertEquals(StepVerifier.Status.UNCONFIRMED, StepVerifier.verify("save_to_file", true, outcome, requested).status)
        } finally {
            root.deleteRecursively()
        }
    }
}
