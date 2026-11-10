package org.ecangi.agent

import android.content.Context
import androidx.room.withTransaction
import java.security.MessageDigest

/** Fail-closed at-most-once reservation, not proof that a telecom action succeeded. */
class HighRiskActionGuard(val context: Context, private val taskId: String) {
    private val db = SovereignDatabase.get(context)
    val approvalTaskId: String get() = taskId
    val approvalDao: SovereignDao get() = db.dao()
    suspend fun reserve(tool: String, destination: String, content: String): Boolean {
        require(tool in setOf("send_sms", "make_call", "contacts_read"))
        val raw = listOf(tool, destination, content, taskId).joinToString("\u0000")
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        return db.withTransaction {
            db.dao().reserveAction(ExecutedActionEntity(
                fingerprint, taskId, tool, "RESERVED_UNCONFIRMED", System.currentTimeMillis()
            )) != -1L
        }
    }
}
