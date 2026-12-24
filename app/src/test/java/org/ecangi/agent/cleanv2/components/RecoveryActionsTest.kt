package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.deepmemory.BackupLedger
import org.ecangi.agent.iaaa.deepmemory.BackupProblem
import org.ecangi.agent.iaaa.deepmemory.Credential
import org.ecangi.agent.iaaa.deepmemory.KeyWrap
import org.ecangi.agent.iaaa.deepmemory.Missing
import org.ecangi.agent.iaaa.deepmemory.RecoveryCode
import org.ecangi.agent.iaaa.deepmemory.RecoveryKeyring
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RecoveryActionsTest {
    private val phone = KeyWrap.newKey()
    private val ring = RecoveryKeyring(object : RecoveryKeyring.Saved {
        private var text: String? = null
        override fun read() = text
        override fun write(text: String) = true.also { this.text = text }
        override fun earlier() = null
    }) { phone }
    private val ledger = BackupLedger(org.ecangi.agent.iaaa.deepmemory.FakePreferences(), File("unused"), null)

    @Test fun nothingIsCalledProtectedBeforeItIs() {
        val empty = RecoveryActions.view(ledger, ring.state(), lost = false, now = 1)
        assertEquals(BackupProblem.NO_CREDENTIAL, empty.problem)
        assertTrue(empty.missing.containsAll(listOf(Missing.SECOND_CREDENTIAL, Missing.SECOND_COPY)))
        ring.set(Credential.CODE_ONE, RecoveryCode.create().toCharArray())
        val one = RecoveryActions.view(ledger, ring.state(), lost = false, now = 1)
        assertEquals(mapOf(Credential.CODE_ONE to null), one.credentials)
        assertTrue(Missing.CREDENTIAL_CHECK in one.missing)
    }
}
