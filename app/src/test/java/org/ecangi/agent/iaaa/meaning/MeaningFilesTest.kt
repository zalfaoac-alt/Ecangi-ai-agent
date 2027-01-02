package org.ecangi.agent.iaaa.meaning

import java.io.File
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MeaningFilesTest {
    @get:Rule val folder = TemporaryFolder()
    private val server = MockWebServer()
    private val text = "0123456789"
    private val dir get() = File(folder.root, "m")
    @Before fun start() = server.start()
    @After fun stop() = server.shutdown()
    private fun files(hash: String = MeaningFiles.sha256(folder.newFile().apply { writeText(text) })) =
        MeaningFiles(dir, listOf(MeaningFiles.Part("a", server.url("/a").toString(), 10, hash)))

    @Test fun aFileIsUsedOnlyWhenItIsTheExpectedOne() = runBlocking {
        server.enqueue(MockResponse().setBody("012345678x"))
        val f = files()
        assertTrue(runCatching { f.fetch() }.exceptionOrNull() is IOException)
        assertFalse(f.ready); assertEquals(0, f.here)
        server.enqueue(MockResponse().setBody(text)); f.fetch()
        assertTrue(f.ready); assertEquals(text, f.file("a").readText())
        f.fetch(); assertEquals("nothing is asked twice", 2, server.requestCount)
        f.remove(); assertFalse(f.ready)
    }

    @Test fun aBrokenDownloadGoesOnWhereItStopped() = runBlocking {
        dir.mkdirs(); File(dir, "a.part").writeText("0123")
        server.enqueue(MockResponse().setResponseCode(206).setBody("456789"))
        val f = files(); assertEquals(4, f.here); f.fetch()
        assertEquals("bytes=4-", server.takeRequest().getHeader("Range")); assertTrue(f.ready)
    }

    @Test fun aSiteThatSendsAllAgainOrTooMuchIsHandled() = runBlocking {
        dir.mkdirs(); File(dir, "a.part").writeText("0123")
        server.enqueue(MockResponse().setBody(text)); val f = files(); f.fetch(); assertTrue(f.ready)
        f.remove(); server.enqueue(MockResponse().setBody(text + text))
        assertTrue(runCatching { f.fetch() }.isFailure); assertFalse(f.ready)
    }

    @Test fun theRealFilesComeFromOneFixedRevision() {
        assertTrue(MeaningFiles.PARTS.all { it.url.startsWith("https://huggingface.co/") &&
            "/resolve/5090578d" in it.url && it.sha256.length == 64 })
    }
}
