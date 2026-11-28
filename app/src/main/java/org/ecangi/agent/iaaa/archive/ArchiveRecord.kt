package org.ecangi.agent.iaaa.archive

import java.security.MessageDigest
import java.util.UUID

/**
 * One original piece of the owner's archive: a message, a decision, a tool outcome. Records are never edited:
 * a correction is a NEW record that names the one it supersedes, so the earlier wording stays retrievable.
 */
data class ArchiveRecord(
    val id: String,
    val sourceRef: String,
    val kind: String,
    val recordedAt: Long,
    val validAt: Long,
    val body: String,
    val supersedes: String = "",
) {
    val sha256: String get() = sha256Hex(body)

    companion object {
        fun create(
            sourceRef: String,
            kind: String,
            body: String,
            validAt: Long,
            recordedAt: Long,
            supersedes: String = "",
            id: String = UUID.randomUUID().toString(),
        ): ArchiveRecord {
            require(sourceRef.isNotBlank()) { "source reference required" }
            require(kind.isNotBlank()) { "kind required" }
            require(body.isNotBlank()) { "empty record" }
            return ArchiveRecord(id, sourceRef, kind, recordedAt, validAt, body, supersedes)
        }

        fun sha256Hex(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}
