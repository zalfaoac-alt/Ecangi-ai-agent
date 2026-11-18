package org.ecangi.agent.security

import org.junit.Assert.*
import org.junit.Test

class SqlCipherHealthTest {
    @Test fun identifiesSqlitePlaintextSignature() {
        val sqlite = byteArrayOf(83, 81, 76, 105, 116, 101, 32, 102,
            111, 114, 109, 97, 116, 32, 51, 0)
        assertTrue(SqlCipherHealth.isPlaintextHeader(sqlite))
        assertFalse(SqlCipherHealth.isPlaintextHeader(byteArrayOf(1, 2, 3)))
        val cipherLike = ByteArray(16) { (it + 1).toByte() }
        assertFalse(SqlCipherHealth.isPlaintextHeader(cipherLike))
    }
}
