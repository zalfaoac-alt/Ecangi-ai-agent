package org.ecangi.agent.e2e

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.iaaa.governance.UpdateCheck
import org.ecangi.agent.iaaa.governance.UpdateCheck.Verdict
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipFile

/** SEC-22 on a phone, with real signed files: Eagle's own, another app's, and Eagle's own changed after signing. */
@RunWith(AndroidJUnit4::class)
class UpdateCheckDeviceTest {
    private val tools = InstrumentationRegistry.getInstrumentation()
    private val app = tools.targetContext.applicationContext
    private val file = File(app.cacheDir, "update-check-test.apk")
    private fun answer() = UpdateCheck.file(app, Uri.fromFile(file))

    @After fun clean() { file.delete() }

    @Test fun eaglesOwnFileIsRecognised() {
        File(app.packageCodePath).copyTo(file, true)
        // A local or test build carries no history, and then says so instead of guessing.
        assertTrue(answer().toString(), answer() == Verdict.SAME || answer() == Verdict.UNKNOWN_LINE)
        assertTrue(UpdateCheck.installed(app).signers.isNotEmpty())
        assertTrue("the copy must not stay", app.cacheDir.list().orEmpty().none { it.startsWith("update") && it != file.name })
    }

    @Test fun anotherAppIsNotAnUpdate() {
        File(tools.context.packageCodePath).copyTo(file, true)
        assertEquals(Verdict.OTHER_APP, answer())
    }

    @Test fun eaglesFileChangedAfterSigningIsRefused() {
        File(app.packageCodePath).copyTo(file, true)
        // One byte inside the app's own code, found by its place in the archive, not a guess at an offset.
        val size = ZipFile(file).use { it.getEntry("classes.dex").compressedSize }
        RandomAccessFile(file, "rw").use { f ->
            // Piece by piece: 64 MB at once is a large part of what an app may hold on this phone.
            val name = "classes.dex".toByteArray(); val piece = ByteArray(1024 * 1024); var from = 0L; var found = -1L
            while (found < 0) {
                f.seek(from); f.readFully(piece, 0, minOf(piece.size.toLong(), f.length() - from).toInt())
                (0..piece.size - name.size).firstOrNull { i -> name.indices.all { piece[i + it] == name[it] } }?.let { found = from + it }
                from += piece.size - name.size
            }
            val at = found + name.size + size / 2
            f.seek(at); val old = f.read(); f.seek(at); f.write(old xor 1)
        }
        assertEquals(Verdict.UNREADABLE, answer())
    }

    @Test fun whatIsNoAppIsRefused() {
        file.writeText("not an app")
        assertEquals(Verdict.UNREADABLE, answer())
    }

    @Test fun aSecondStartOfTheSameEagleRecordsNothing() {
        UpdateCheck.atStart(app)
        assertNull(UpdateCheck.atStart(app))
    }
}
