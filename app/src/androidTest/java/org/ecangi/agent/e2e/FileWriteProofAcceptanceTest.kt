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

    @Test fun arabicSavedTextNameRoundTripsWithoutChangingContent() = runBlocking {
        val device = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(device.cacheDir.toPath(), "eagle-arabic-file").toFile()
        val isolated = object : ContextWrapper(device) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir() = root
        }
        try {
            val name = "ملاحظات الشحنة.txt"
            val content = "البضاعة وصلت إلى المرفأ"
            val args = JSONObject().put("filename", name).put("content", content)
            val receipt = SaveToFileNativeTool(isolated).execute(args)
            assertTrue(StepVerifier.verify("save_to_file", true, receipt, args).verified)
            assertEquals(content, root.resolve("agent_outputs").resolve(name).readText(Charsets.UTF_8))
            val read = JSONObject(org.ecangi.agent.iaaa.ReadFileNativeTool(isolated)
                .execute(JSONObject().put("filename", name)))
            assertEquals(name, read.getString("filename"))
            assertEquals(content, read.getString("content"))
            val duplicate = runCatching { SaveToFileNativeTool(isolated).execute(args.put("content", "changed")) }
            assertTrue(duplicate.isFailure)
            assertEquals(content, root.resolve("agent_outputs").resolve(name).readText(Charsets.UTF_8))
        } finally { root.deleteRecursively() }
    }

    @Test fun savedPdfCanBeReadLocallyWithExplicitPageCoverage() = runBlocking {
        val device = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(device.cacheDir.toPath(), "eagle-pdf-read").toFile()
        val isolated = object : ContextWrapper(device) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir() = root
        }
        try {
            val name = "تقرير.pdf"
            val text = "Shipment report 12345"
            val receipt = JSONObject(SaveToFileNativeTool(isolated).execute(
                JSONObject().put("filename", name).put("content", text)))
            assertTrue(receipt.getBoolean("saved"))
            val read = JSONObject(org.ecangi.agent.iaaa.ReadFileNativeTool(isolated)
                .execute(JSONObject().put("filename", name)))
            assertEquals("ok", read.getString("status"))
            assertEquals(name, read.getString("filename"))
            assertEquals("pdf", read.getString("format"))
            assertTrue(read.getString("content").contains(text))
            assertEquals(1, read.getJSONObject("coverage").getInt("total_pages"))
            assertEquals(1, read.getJSONObject("coverage").getJSONArray("text_pages").getInt(0))
            assertEquals(0, read.getJSONObject("coverage").getJSONArray("unread_pages").length())
        } finally { root.deleteRecursively() }
    }
}
