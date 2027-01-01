package org.ecangi.agent.iaaa.deepmemory

import org.junit.Assert.assertEquals
import org.junit.Test

/** MemoryRestoreVerification's report of absent sections (the content checks are in C2ClosureTest and C2RestoreTest).
 * */
class MemoryRestoreVerificationTest {
    @Test fun sectionsABackupDoesNotCarryAreNamed() {
        val v1 = MemoryRestoreInput.parse("""{"format":"eagle-memory","version":1,"exported":1,"facts":[]}""")
        assertEquals(listOf("explicit notes", "usage, sources, improvement records and settings"),
            MemoryRestoreVerification.notInBackup(v1))
        val withExtras = MemoryRestoreInput.parse("""{"format":"eagle-memory","version":1,"exported":1,"facts":[],
            "extras":{"v":1,"sources_unreadable":true}}""")
        assertEquals(listOf("explicit notes", "sources (unreadable when this backup was made)"),
            MemoryRestoreVerification.notInBackup(withExtras))
    }
}
