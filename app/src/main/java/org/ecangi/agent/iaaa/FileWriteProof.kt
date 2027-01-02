package org.ecangi.agent.iaaa

import java.security.MessageDigest
import org.json.JSONObject

internal object FileWriteProof {
    fun digest(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** GPT G30-01: a file he wanted empty is written too; only a read-back with the digest of nothing proves it. */
    fun sized(receipt: JSONObject?): Boolean = when (val n = (receipt?.opt("bytes") as? Number)?.toLong() ?: -1) {
        0L -> receipt?.opt("readBack") == true && receipt.opt("content_sha256") == digest(ByteArray(0))
        else -> n > 0
    }
}
