package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** MR-01: what an interrupted or repeated preparation used to lose or leave behind. */
class LostKeyEvidenceTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = KeyWrap.newKey()
    private fun sealed(text: String) = MemoryCrypto.seal(key, text.toByteArray())
    private fun setAside(root: File, now: Long) = LostKeyRecovery.setAside(File(root, "files").apply { mkdirs() },
        File(root, "no-backup").apply { mkdirs() }, File(root, "db").apply { mkdirs() }, now)
    private fun values(phone: FakePhone) = phone.getSharedPreferences("deepmemory", 0).all.values.map { "$it" }.toSet()

    @Test fun preparingAgainAfterAnInterruptionKeepsTheKeyringOfTheLostKey() {
        val phone = FakePhone(tmp.root)
        phone.getSharedPreferences("deepmemory", 0).edit().putString("recovery_ring", "ring").commit()
        repeat(3) { RecoveryKeyring.setAside(phone) }
        assertEquals(setOf("ring"), values(phone))
        assertFalse(phone.getSharedPreferences("deepmemory", 0).contains("recovery_ring"))
    }

    @Test fun aSecondLossDoesNotReplaceWhatTheFirstOneKept() {
        val phone = FakePhone(tmp.root)
        listOf("first", "second").forEach {
            phone.getSharedPreferences("deepmemory", 0).edit().putString("recovery_ring", it).commit()
            RecoveryKeyring.setAside(phone)
        }
        assertEquals(setOf("first", "second"), values(phone))
    }

    @Test fun thePassphraseKeyOfEarlierVersionsIsKeptAsideToo() {
        val phone = FakePhone(tmp.root)
        phone.getSharedPreferences("deepmemory", 0).edit().putString("backup_key", "k").putString("backup_salt", "s")
            .commit()
        RecoveryKeyring.setAside(phone)
        assertEquals(setOf("k", "s"), values(phone))
    }

    @Test fun aFileThatComesBackUnderTheSameNameNeverReplacesTheOneAlreadyKept() {
        val root = tmp.newFolder("again")
        val file = File(root, "files/chat_sessions.json").apply { parentFile?.mkdirs() }
        val first = sealed("first").also(file::writeBytes)
        setAside(root, 7)
        val second = sealed("second").also(file::writeBytes)
        setAside(root, 7)
        val kept = File(root, "files/lost-key-7/files").listFiles().orEmpty().map { it.readBytes().toList() }.toSet()
        assertEquals(setOf(first.toList(), second.toList()), kept)
    }

    /** The radar's and the connected apps' records are sealed with the same key; left behind, they fail for good. */
    @Test fun everyStoreSealedWithTheLostKeyIsSetAsideNotOnlyTheDatabases() {
        val root = tmp.newFolder("stores")
        val radar = File(root, "no-backup/radar_state.json").apply { parentFile?.mkdirs() }
        val bytes = sealed("radar").also(radar::writeBytes)
        val stop = File(root, "no-backup/eagle_stop_guard.created").apply { writeText("1") }
        setAside(root, 8)
        assertFalse(radar.exists())
        assertArrayEquals(bytes, File(root, "files/lost-key-8/no-backup/radar_state.json").readBytes())
        assertEquals("his Stop is not touched", "1", stop.readText())
    }

    @Test fun anUncommittedRestoreMarkDoesNotBlockTheNewMemory() {
        val root = tmp.newFolder("mark")
        val files = File(root, "files").apply { mkdirs() }
        File(files, "memory-restore-progress.new").writeText("half")
        setAside(root, 9)
        assertFalse(MemoryRestoreJournal(File(files, "memory-restore-progress")).pending())
        assertEquals("half", File(files, "lost-key-9/files/memory-restore-progress.new").readText())
    }
}
