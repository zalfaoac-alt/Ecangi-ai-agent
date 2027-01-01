package org.ecangi.agent.iaaa.library

import java.io.File
import java.io.IOException
import javax.crypto.spec.SecretKeySpec
import org.ecangi.agent.iaaa.deepmemory.Credential
import org.ecangi.agent.iaaa.deepmemory.MemoryBackupSlots
import org.ecangi.agent.iaaa.deepmemory.PhonePlace
import org.ecangi.agent.iaaa.deepmemory.RecoveryCode
import org.ecangi.agent.iaaa.deepmemory.RecoveryKeyring
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LibraryBackupTest {
    @get:Rule val tmp = TemporaryFolder()
    private val code = RecoveryCode.create()
    private val rings = RecoveryKeyring(object : RecoveryKeyring.Saved {
        private var text: String? = null
        override fun read() = text
        override fun write(text: String) = true.also { this.text = text }
        override fun earlier() = null
    }) { SecretKeySpec(ByteArray(32) { 3 }, "AES") }.also { it.set(Credential.CODE_ONE, code.toCharArray()) }
    private val ring get() = checkNotNull(rings.state())
    private val library by lazy { ResearchLibrary(File(tmp.root, "library")) }
    private val dir by lazy { File(tmp.root, "copies") }
    private val place by lazy { PhonePlace(dir) }
    private fun files() = dir.list().orEmpty().toSortedSet()
    private fun write(to: MemoryBackupSlots.Place = place): LibraryBackup.Written {
        LibraryBackup.assign(library)
        return LibraryBackup.write(library, ring, to)
    }
    private fun fill(n: Int, chars: Int = 10) = repeat(n) {
        library.keep(LibraryFixture.item("r$it", at = it + 1L), listOf(LibraryFixture.page("x".repeat(chars) + it)))
    }

    @Test fun aNewPhoneGetsEveryResearchBackWithTheCodeAlone() {
        fill(3)
        assertEquals(LibraryBackup.Written(1, 1, true), write())
        val read = LibraryBackup.read(place, code.toCharArray())
        assertEquals(3, LibraryBackup.proven(library, read))
        val fresh = ResearchLibrary(File(tmp.root, "fresh"))
        assertEquals(LibraryBackup.Restored(3, 0, 0), LibraryBackup.restore(fresh, read))
        assertEquals(library.item("r1"), fresh.item("r1"))
        assertEquals(library.pages("r1"), fresh.pages("r1"))
        assertEquals("a second time changes nothing", LibraryBackup.Restored(0, 3, 0), LibraryBackup.restore(fresh, read))
    }

    @Test fun aLargeLibraryIsManyFilesAndAChangeWritesOnlyItsOwn() {
        fill(5, chars = 1_500_000)
        assertEquals(LibraryBackup.Written(3, 3, true), write())
        val before = files()
        assertEquals("nothing changed, nothing written", LibraryBackup.Written(3, 0, true), write())
        library.dropPages(setOf("r0"))
        assertEquals(LibraryBackup.Written(3, 1, true), write())
        assertEquals(3, files().size)
        assertEquals(2, files().intersect(before).size)
        assertEquals(5, LibraryBackup.proven(library, LibraryBackup.read(place, code.toCharArray())))
    }

    @Test fun anInterruptedWriteLeavesTheEarlierCopyWhole() {
        fill(2)
        write()
        val good = files()
        library.keep(LibraryFixture.item("new", at = 99), emptyList())
        val cut = object : MemoryBackupSlots.Place by place {
            override fun write(name: String, bytes: ByteArray) { place.write(name, bytes.copyOf(20)); throw IOException("cut") }
        }
        assertThrows(IOException::class.java) { write(cut) }
        assertTrue(files().containsAll(good))
        val silent = object : MemoryBackupSlots.Place by place {
            override fun write(name: String, bytes: ByteArray) = place.write(name, bytes.copyOf(bytes.size - 1))
        }
        assertFalse(write(silent).whole)
        assertTrue(files().containsAll(good))
        assertTrue(write().whole)
        assertEquals(1, files().size)
        assertEquals(3, LibraryBackup.proven(library, LibraryBackup.read(place, code.toCharArray())))
    }

    @Test fun aFileThatRottedInTheFolderIsWrittenAgainAndCountedWhenRead() {
        fill(1)
        write()
        val file = File(dir, files().single())
        file.writeBytes(file.readBytes().also { it[it.size - 3] = (it[it.size - 3] + 1).toByte() })
        assertEquals(1, LibraryBackup.read(place, code.toCharArray()).damaged)
        assertEquals(LibraryBackup.Written(1, 1, true), write())
        assertEquals(0, LibraryBackup.read(place, code.toCharArray()).damaged)
    }

    @Test fun anotherSecretOpensNothingAndSaysSo() {
        fill(1); write()
        val read = LibraryBackup.read(place, RecoveryCode.create().toCharArray())
        assertEquals(listOf(1, 1, 0), listOf(read.files, read.foreign, read.items.size))
    }

    @Test fun afterANewCredentialTheNewFilesReplaceTheOldOnesAndStrangersStay() {
        fill(1); write()
        File(dir, "holiday.jpg").writeText("his own")
        val old = files()
        val other = RecoveryCode.create()
        rings.set(Credential.CODE_ONE, other.toCharArray())
        assertTrue(write().whole)
        assertTrue("holiday.jpg" in files())
        assertEquals(1, LibraryBackup.proven(library, LibraryBackup.read(place, other.toCharArray())))
        assertEquals(2, files().size)
        assertNotEquals(old, files())
    }

    @Test fun whatHeThrewAwayIsNotCarriedFurtherAndNotBroughtBack() {
        fill(2); write()
        val read = LibraryBackup.read(place, code.toCharArray())
        library.trash(setOf("r0"))
        write()
        assertEquals(listOf("r1"), LibraryBackup.read(place, code.toCharArray()).items.map { it.first.id })
        assertEquals(0, LibraryBackup.restore(library, read).added)
    }
}
