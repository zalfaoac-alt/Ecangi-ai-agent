package org.ecangi.agent.e2e

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.iaaa.governance.UpdateCheck
import org.ecangi.agent.iaaa.governance.UpdateCheck.Verdict
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.CRC32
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

    /** GPT G21-05: the changed byte lies inside the code itself, and the archive around it is still whole. */
    @Test fun eaglesFileChangedAfterSigningIsRefused() {
        File(app.packageCodePath).copyTo(file, true)
        val other = "AndroidManifest.xml"
        val (size, manifest) = ZipFile(file).use { it.getEntry(CODE).compressedSize to read(it, other) }
        RandomAccessFile(file, "rw").use { f ->
            val at = codeStarts(f) + size / 2
            f.seek(at); val old = f.read(); f.seek(at); f.write(old xor 1)
        }
        ZipFile(file).use { zip ->
            assertEquals("the archive itself is whole", size, zip.getEntry(CODE).compressedSize)
            assertArrayEquals("nothing beside the code was touched", manifest, read(zip, other))
            val sum = CRC32()
            val readable = runCatching { zip.getInputStream(zip.getEntry(CODE)).use { i ->
                val piece = ByteArray(64 * 1024); while (true) { val n = i.read(piece); if (n < 0) break; sum.update(piece, 0, n) } } }.isSuccess
            assertTrue("the code is no longer what was signed", !readable || sum.value != zip.getEntry(CODE).crc)
        }
        assertEquals(Verdict.UNREADABLE, answer())
    }

    private fun read(zip: ZipFile, name: String) = zip.getInputStream(zip.getEntry(name)).use { it.readBytes() }

    /** Where the bytes of the code begin: after its own local header (signature, 26 bytes on the lengths of name and extra field). */
    private fun codeStarts(f: RandomAccessFile): Long {
        val name = CODE.toByteArray(); val head = byteArrayOf(0x50, 0x4B, 3, 4); val piece = ByteArray(1024 * 1024); var from = 0L
        while (from < f.length()) {
            // Piece by piece: 64 MB at once is a large part of what an app may hold on this phone.
            val length = minOf(piece.size.toLong(), f.length() - from).toInt()
            f.seek(from); f.readFully(piece, 0, length)
            val found = (0..length - HEADER - name.size).firstOrNull { i ->
                head.indices.all { piece[i + it] == head[it] } && name.indices.all { piece[i + HEADER + it] == name[it] } && two(piece, i + NAME_LENGTH) == name.size }
            if (found != null) return from + found + HEADER + name.size + two(piece, found + NAME_LENGTH + 2)
            from += piece.size - HEADER - name.size
        }
        error("no local header of $CODE")
    }

    private fun two(b: ByteArray, at: Int) = (b[at].toInt() and 255) or ((b[at + 1].toInt() and 255) shl 8)

    @Test fun whatIsNoAppIsRefused() {
        file.writeText("not an app")
        assertEquals(Verdict.UNREADABLE, answer())
    }

    @Test fun aSecondStartOfTheSameEagleRecordsNothing() {
        UpdateCheck.atStart(app)
        assertNull(UpdateCheck.atStart(app))
    }

    private companion object {
        const val CODE = "classes.dex"
        const val HEADER = 30
        const val NAME_LENGTH = 26
    }
}
