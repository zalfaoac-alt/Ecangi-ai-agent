package org.ecangi.agent.iaaa.deepmemory

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CommitGateTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = KeyWrap.newKey()
    private val refuse = CommitGate { false }

    @Before fun sealed() { DeviceKey.override = { key } }
    @After fun reset() { DeviceKey.override = null; SecureJson.vault = null }

    @Test fun aRefusedSaveLeavesTheRecordAndNothingBesideIt() {
        val file = File(tmp.root, "learning_experience.json")
        assertFalse(SecureJson.writeWhen(file, "[0]", refuse))
        assertEquals("not even the sealed bytes stay", emptyList<String>(), tmp.root.list().orEmpty().toList())
        SecureJson.write(file, "[1]")
        val before = file.readBytes()
        assertFalse(SecureJson.writeWhen(file, "[2]", refuse))
        assertTrue(before.contentEquals(file.readBytes()))
        assertFalse(File(file.path + ".tmp").exists())
        assertTrue(SecureJson.writeWhen(file, "[3]", CommitGate.ALWAYS))
        assertEquals("[3]", SecureJson.text(file))
    }

    @Test fun aRefusedVaultRecordStaysAsItWasAlsoWhenItWasDamaged() {
        val vault = InMemoryVault(tmp.root)
        SecureJson.vault = vault
        val file = File(tmp.root, "improvement_log.json")
        listOf("[1]", "[2]").forEach { SecureJson.write(file, it) }
        assertFalse(SecureJson.writeWhen(file, "[3]", refuse))
        assertEquals("[2]", SecureJson.text(file))
        val good = checkNotNull(vault.load("improvement_log.json")?.prev)
        val broken = EagleVault.Row(byteArrayOf(1, 2, 3), good)
        vault.docs["improvement_log.json"] = broken
        assertFalse(SecureJson.writeWhen(file, "[4]", refuse))
        assertTrue(broken === vault.docs["improvement_log.json"])
        assertTrue(SecureJson.writeWhen(file, "[4]", CommitGate.ALWAYS))
        assertEquals("[4]", SecureJson.text(file))
        SecureJson.recovered = null
    }

    /** Where learning is stored on the phone: its own sealed files, not rows of the vault. */
    @Test fun theLearningRecordsAreFilesOfTheirOwn() {
        SecureJson.vault = InMemoryVault(tmp.root)
        for (name in listOf("learning_experience.json", "learning_inbox.json"))
            assertFalse(name, SecureJson.isRouted(File(tmp.root, name)))
    }
}
