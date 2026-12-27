package org.ecangi.agent.iaaa.deepmemory

import java.io.File

/** File-backed memory commit: prepared by SecureJson under its per-file lock, never a vault write. */
internal object SecureFileWrite {
    fun write(file: File, text: String, gate: CommitGate): Boolean {
        if (DeviceKey.lost) throw SecureJson.Damaged("the phone's memory key is gone: restore from the passphrase backup")
        val next = SecureJson.encode(text)
        if (!file.exists()) return atomicReplace(file, next, gate)
        val old = file.readBytes()
        // Decryption alone is insufficient: malformed JSON must never become the last good previous copy.
        val readable = runCatching { VaultMigration.wellFormed(SecureJson.decode(old)) }.run { opened() && getOrThrow() }
        if (!readable) {
            if (DeviceKey.get() == null) throw SecureJson.Damaged("refusing to overwrite unreadable ${file.name}")
            return atomicReplace(file, next, CommitGate { replace ->
                gate.commit {
                    SecureJson.moveAside(file, ".damaged-" + System.currentTimeMillis())
                    SecureJson.setAside = file.name
                    replace()
                }
            })
        }
        val previous = File(file.path + ".prev")
        // Do not silently continue if preserving the previous good generation is impossible.
        if (previous.exists() && !previous.isFile) throw SecureJson.Damaged("cannot preserve previous memory generation")
        val sealed = if (MemoryCrypto.isSealed(old)) old else SecureJson.encode(String(old, Charsets.UTF_8))
        // Nested staging: each temporary file is flushed before the single outer decision, so refusing it leaves
        // both current and previous files untouched. A failed rotation throws rather than claiming success.
        return atomicReplace(previous, sealed, CommitGate { rotate ->
            atomicReplace(file, next, CommitGate { replace ->
                gate.commit { rotate(); replace() }
            })
        })
    }
}
