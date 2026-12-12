package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import android.net.Uri

internal object PhoneTransferFile {
    fun write(context: Context, target: Uri, pass: CharArray, json: String) {
        require(pass.size >= 8)
        MemoryRestoreInput.parse(json)
        val salt = MemoryCrypto.newSalt()
        val bytes = MemoryBackup.seal(MemoryCrypto.passphraseKey(pass, salt), salt, json)
        require(bytes.size <= 32 * 1024 * 1024)
        val resolver = context.contentResolver
        requireNotNull(resolver.openOutputStream(target, "wt")).use { it.write(bytes) }
        val reopened = requireNotNull(resolver.openInputStream(target)).use(MemoryBackupSlots::boundedRead)
        check(bytes.contentEquals(reopened)) { "Transfer file could not be verified" }
    }
}
