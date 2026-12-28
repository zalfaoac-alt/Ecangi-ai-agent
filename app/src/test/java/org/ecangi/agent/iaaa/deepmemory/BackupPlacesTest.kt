package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BackupPlacesTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun anInterruptedWriteInsideEagleNeverReplacesTheCopyBeforeIt() {
        val dir = File(tmp.root, "copies")
        val place = PhonePlace(dir)
        assertNull(place.read("a.eagle"))
        assertTrue(place.names().isEmpty())
        place.write("a.eagle", byteArrayOf(1, 2))
        File(dir, "a.eagle.part").writeBytes(byteArrayOf(9))   // the process died while writing
        assertArrayEquals(byteArrayOf(1, 2), place.read("a.eagle"))
        assertEquals("a.eagle", place.newest()?.name)
        place.write("a.eagle", byteArrayOf(3))
        assertArrayEquals(byteArrayOf(3), place.read("a.eagle"))
        assertEquals(setOf("a.eagle"), place.names())
        place.delete("a.eagle")
        assertNull(place.newest())
    }

    @Test fun choosingTheLatestReadableBackupCannotLoadAnOversizedCopyIntoMemory() {
        File(tmp.root, "oversized.eagle").writeText("synthetic file")
        val max = MemoryBackupSlots.MAX_BYTES.toLong()
        var delivered = 0L
        val place = PhonePlace(tmp.root) {
            object : java.io.InputStream() {
                override fun read(): Int = if (delivered >= max + 2_000_000L) -1 else { delivered++; 0 }
                override fun read(bytes: ByteArray, off: Int, len: Int): Int {
                    val count = minOf(len.toLong(), max + 2_000_000L - delivered).toInt()
                    if (count <= 0) return -1
                    bytes.fill(0, off, off + count)
                    delivered += count
                    return count
                }
            }
        }
        assertTrue(runCatching { place.newestFor("synthetic".toCharArray()) }.isFailure)
        assertTrue("backup candidate read $delivered bytes", delivered <= max + 8192L)
    }

    @Test fun aLinkedUnfinishedBackupCannotOverwriteThePreviousCopyOrAnotherFile() {
        val dir = File(tmp.root, "copies").apply { mkdirs() }
        val place = PhonePlace(dir)
        place.write("a.eagle", byteArrayOf(1, 2))
        val victim = File(tmp.root, "unrelated").apply { writeText("preserve synthetic bytes") }
        java.nio.file.Files.createSymbolicLink(File(dir, "a.eagle.part").toPath(), victim.toPath())
        val result = runCatching { place.write("a.eagle", byteArrayOf(9)) }
        assertTrue(result.isFailure)
        assertEquals("preserve synthetic bytes", victim.readText())
        assertArrayEquals(byteArrayOf(1, 2), place.read("a.eagle"))
    }

    @Test fun aNewerCopyWithOtherCredentialsNeverHidesTheOneHisSecretOpens() {
        val place = PhonePlace(tmp.root)
        fun copy(name: String, code: String, at: Long) {
            val id = KeyWrap.random(BackupEnvelope.ID_BYTES)
            val key = KeyWrap.newKey()
            val body = checkNotNull(RecoveryCode.normalize(code.toCharArray()))
            val slot = KeyWrap.wrap(id, Credential.CODE_ONE, body, key)
            place.write(name, BackupEnvelope.seal(key, BackupEnvelope.Header(id, listOf(slot)), name.toByteArray()))
            assertTrue(File(tmp.root, name).setLastModified(at))
        }
        val his = RecoveryCode.create()
        copy("old.eagle", his, 1_000)
        copy("mine.eagle", his, 2_000_000)
        copy("after-a-new-start.eagle", RecoveryCode.create(), 3_000_000)
        assertEquals("mine.eagle", place.newestFor(his.toCharArray()).name)
        assertTrue(runCatching { place.newestFor(RecoveryCode.create().toCharArray()) }.isFailure)
    }
}
