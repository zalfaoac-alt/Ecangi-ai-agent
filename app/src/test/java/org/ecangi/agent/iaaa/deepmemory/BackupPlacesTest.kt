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
