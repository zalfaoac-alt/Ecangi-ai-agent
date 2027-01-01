package org.ecangi.agent.iaaa

import java.security.MessageDigest

internal object FileWriteProof {
    fun digest(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
