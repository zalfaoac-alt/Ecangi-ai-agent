package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.StorageRecovery
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Decides, at the very end of a write, whether it takes effect (audit AL-01-R1). Everything slow or able to hang
 * (sealing, writing the new bytes, forcing them to storage) is over by then; [commit] runs the one indivisible step
 * that makes them current, or returns false without running it, and then nothing of the write remains.
 */
fun interface CommitGate {
    fun commit(step: () -> Unit): Boolean

    companion object {
        /** For everything that needs no permission at its last step. */
        val ALWAYS = CommitGate { step -> step(); true }
    }
}

/** [bytes] replace [file] in one rename, when [gate] still allows it; otherwise they are removed. */
internal fun atomicReplace(file: File, bytes: ByteArray, gate: CommitGate = CommitGate.ALWAYS): Boolean {
    // The name is fixed (other stores look for it), so two writers of one file take turns.
    val tmp = File(file.path + ".tmp")
    synchronized(StorageRecovery.lockOf(tmp)) {
        var done = false
        try {
            FileOutputStream(tmp).use { it.write(bytes); it.fd.sync() }
            done = gate.commit {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            }
            return done
        } finally {
            if (!done && tmp.isFile) tmp.delete()   // refused, or stopped half way (a full phone): nothing of it stays
        }
    }
}
