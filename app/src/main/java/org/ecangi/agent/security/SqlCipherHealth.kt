package org.ecangi.agent.security

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.SovereignDatabase
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONObject
import java.io.FileInputStream

/** Check cipher opened a usable database and that the on-disk file is not SQLite plaintext. */
object SqlCipherHealth {
    private val plaintextHeader = byteArrayOf(
        83, 81, 76, 105, 116, 101, 32, 102, 111, 114, 109, 97, 116, 32, 51, 0
    )
    fun isPlaintextHeader(bytes: ByteArray): Boolean =
        bytes.size >= plaintextHeader.size && bytes.take(16).toByteArray()
            .contentEquals(plaintextHeader)

    suspend fun diagnose(context: Context): String = withContext(Dispatchers.IO) {
        if (IgnacioEncryptedRoom.isRobolectric()) return@withContext "TEST_HARNESS_UNENCRYPTED"
        // This access forces Room to open using the configured SQLCipher factory.
        SovereignDatabase.get(context).dao().recentApprovedFacts(1)
        val file = context.getDatabasePath("ignacio-sovereign-encrypted-v1.db")
        check(file.isFile && file.length() >= 16L) { "ENCRYPTED_DATABASE_NOT_CREATED" }
        val header = ByteArray(16)
        FileInputStream(file).use { input ->
            check(input.read(header) == header.size) { "CANNOT_READ_DATABASE_HEADER" }
        }
        check(!isPlaintextHeader(header)) { "UNEXPECTED_PLAINTEXT_DATABASE_HEADER" }
        "SQLCIPHER_ROOM_OPENED; NON_PLAINTEXT_HEADER_CONFIRMED"
    }
}

class CheckLocalEncryptionTool(private val context: Context) : NativeTool {
    override val definition = ToolDefinition(
        "check_local_encryption",
        "Perform local read-only verification that the production Room database opens through SQLCipher and does not have a plaintext SQLite file header. Does not read private contents.",
        JSONObject("""{"type":"object","properties":{},"required":[],"additionalProperties":false}""")
    )
    override suspend fun execute(arguments: JSONObject): String {
        require(arguments.length() == 0)
        return JSONObject().put("database",
            SqlCipherHealth.diagnose(context)).toString()
    }
}
