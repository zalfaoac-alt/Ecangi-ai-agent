package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** VaultQuarantine's conversion of kept records (listing and deletion are covered in C2RestoreTest). */
class VaultQuarantineTest {
    private fun item(name: String) = VaultQuarantine.Item.File(File("$name.conflict-1"), name, 1, "test")

    @Test fun aKeptRecordBecomesABackupHoldingOnlyItsOwnSection() {
        val notes = MemoryRestoreInput.parse(VaultQuarantine.asBackup(item("sovereign_memory_trash.json"),
            """[{"id":"n1","key":"city","value":"Beirut","timestamp":1}]"""))
        assertEquals(listOf("n1"), notes.explicit!!.trash.map { it.id })
        assertTrue(notes.explicit!!.active.isEmpty())
        val usage = MemoryRestoreInput.parse(VaultQuarantine.asBackup(item("usage.json"),
            """{"2026-12-01":{"calls":3,"input":0,"cached":0,"output":0}}"""))
        assertEquals(3L, usage.extras!!.usage.values.single().calls)
    }

    @Test fun anUnknownRecordIsRefused() {
        assertTrue(runCatching { VaultQuarantine.asBackup(item("unknown.json"),
            "{}") }.exceptionOrNull() is SecureJson.Damaged)
    }
}
