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
}
