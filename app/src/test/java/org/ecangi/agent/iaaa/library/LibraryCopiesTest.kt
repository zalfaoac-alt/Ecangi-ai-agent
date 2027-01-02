package org.ecangi.agent.iaaa.library

import java.io.File
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.deepmemory.Credential
import org.ecangi.agent.iaaa.deepmemory.FakePhone
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.ecangi.agent.iaaa.deepmemory.RecoveryCode
import org.ecangi.agent.iaaa.perf.PhoneRoom
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LibraryCopiesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val phone by lazy { FakePhone(tmp.root) }
    private val code = RecoveryCode.create()
    private val room = PhoneRoom.free

    @Before fun start() = phone.start()
    @After fun stop() { FakePhone.stop(); PhoneRoom.free = room }

    @Test fun withoutACredentialNothingIsCopiedAndHeIsToldWhy() = runBlocking {
        assertTrue("an empty library needs no copy", LibraryCopies.run(phone))
        ResearchLibrary.of(phone).keep(LibraryFixture.item("a"), emptyList())
        assertFalse(LibraryCopies.run(phone))
        assertEquals(LibraryCopies.Trouble.NO_CREDENTIAL, LibraryCopies.state(phone).trouble)
    }

    @Test fun theCopyIsTriedWithWhatHeTypesAndComesBack() = runBlocking {
        val library = ResearchLibrary.of(phone)
        library.keep(LibraryFixture.item("a"), listOf(LibraryFixture.page()))
        MemoryBackup.setCredential(phone, Credential.CODE_ONE, code.toCharArray())
        assertTrue(LibraryCopies.run(phone, now = 7))
        assertEquals(LibraryCopies.State(7, 1, false, null, 0), LibraryCopies.state(phone))
        assertEquals(0 to 1, LibraryCopies.trial(phone, "wrong words".toCharArray()))
        assertEquals(0L, LibraryCopies.state(phone).provenAt)
        assertEquals(1 to 1, LibraryCopies.trial(phone, code.toCharArray(), now = 9))
        assertEquals(9L, LibraryCopies.state(phone).provenAt)
        File(phone.filesDir, ResearchLibrary.FOLDER).deleteRecursively()
        assertNull(LibraryCopies.restore(phone, null, "wrong words".toCharArray()))
        assertEquals(1, LibraryCopies.restore(phone, null, code.toCharArray())?.added)
        assertEquals(LibraryFixture.item("a"), library.item("a"))
    }

    @Test fun aFullPhoneIsNamedAndTheLastGoodCopyStays() = runBlocking {
        val library = ResearchLibrary.of(phone)
        library.keep(LibraryFixture.item("a"), emptyList())
        MemoryBackup.setCredential(phone, Credential.CODE_ONE, code.toCharArray())
        LibraryCopies.run(phone)
        library.keep(LibraryFixture.item("b"), emptyList())
        PhoneRoom.free = { 0 }
        assertFalse(LibraryCopies.run(phone))
        assertEquals(LibraryCopies.Trouble.PHONE_FULL, LibraryCopies.state(phone).trouble)
        PhoneRoom.free = room
        assertEquals(1, LibraryCopies.trial(phone, code.toCharArray()).first)
    }

    @Test fun onlyWhatTimeCanCureIsTriedAgainSoon() {
        assertEquals(listOf(LibraryCopies.Trouble.PHONE_FULL, LibraryCopies.Trouble.FAILED),
            LibraryCopies.Trouble.entries.filter(LibraryCopies::again))
        assertFalse(LibraryCopies.again(null))
    }
}
