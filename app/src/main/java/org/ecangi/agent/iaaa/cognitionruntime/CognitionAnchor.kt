package org.ecangi.agent.iaaa.cognitionruntime

import org.ecangi.agent.iaaa.StorageRecovery
import org.ecangi.agent.iaaa.deepmemory.CommitGate
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.deepmemory.atomicReplace
import org.ecangi.agent.iaaa.improve.*
import org.json.JSONObject
import java.io.File
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.nio.file.Files
import java.nio.file.LinkOption

/**
 * Device-key authenticated, separate from candidate snapshots. Never falls back to an old anchor or silently
 * initializes existing history. This is an app-private synthetic lab, not a reviewer identity or rollback-proof
 * remote authority. No user prompts, credentials, project memories or production settings are stored here.
 */
internal class CognitionAnchor(private val file: File, private val gate: CommitGate) : HistoryAnchorAuthority {
    private val lock = StorageRecovery.lockOf(file)
    private companion object {
        const val MAX_ANCHOR_BYTES = 4096L
        const val MAX_HISTORY_RECORDS = 10_000
    }
    private fun present() = Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS)
    override fun read(): ImprovementHistory.Anchor? = synchronized(lock) { readExact() }

    private fun readExact(): ImprovementHistory.Anchor? {
        if (!present()) return null
        check(Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS) && file.length() in 1..MAX_ANCHOR_BYTES)
        val bytes = file.readBytes()
        check(!DeviceKey.onPhone || MemoryCrypto.isSealed(bytes))
        val value = JSONObject(SecureJson.decode(bytes))
        check(value.length() == 2 && value.has("head") && value.has("count"))
        val count = value.get("count") as? Int ?: error("Invalid count")
        val head = value.get("head") as? String ?: error("Invalid head")
        check(count in 1..MAX_HISTORY_RECORDS && head.matches(Regex("[a-f0-9]{64}")))
        return ImprovementHistory.Anchor(count, head)
    }

    override fun seal(expected: ImprovementHistory.Anchor?, next: ImprovementHistory.Anchor): Boolean = synchronized(lock) {
        if (readExact() != expected || next.count != (expected?.count ?: 0) + 1) false else {
            val bytes = SecureJson.encode(JSONObject().put("head", next.head).put("count", next.count).toString())
            atomicReplace(file, bytes, gate)
        }
    }
}

internal fun openCognitionJournal(root: File, gate: CommitGate): HistoryJournal? =
    synchronized(StorageRecovery.lockOf(root)) {
        runCatching { openLockedJournal(root, gate) }.getOrNull()
    }

private fun openLockedJournal(root: File, gate: CommitGate): HistoryJournal? {
    if (!root.exists()) check(root.mkdir())
    check(Files.isDirectory(root.toPath(), LinkOption.NOFOLLOW_LINKS))
    val snapshots = File(root, "snapshots")
    if (!snapshots.exists()) check(snapshots.mkdir())
    check(Files.isDirectory(snapshots.toPath(), LinkOption.NOFOLLOW_LINKS))
    val anchorFile = File(root, "anchor.sealed")
    if (!anchorFile.exists() && root.list()?.any { it != "snapshots" } != false) return null
    val anchor = CognitionAnchor(anchorFile, gate)
    val journal = AnchoredFileJournal(snapshots, anchor)
    return if (journal.read() != null) journal else recoverInitial(root, snapshots, anchor, journal, gate)
}

private fun recoverInitial(root: File, snapshots: File, anchor: CognitionAnchor,
                           journal: AnchoredFileJournal, gate: CommitGate): HistoryJournal? {
    val initial = ImprovementHistory.initialize(ControlledLab.baseline)
    // A missing anchor next to any existing archive is not pristine. Never adopt an orphan.
    val canRecover = anchor.read() != null ||
        (snapshots.list()?.isNotEmpty() == false && anchor.seal(null, initial.anchor))
    // Publish the deterministic genesis only after its independently sealed authority is durable.
    // A crash after sealing but before the snapshot can now resume without trusting archive bytes.
    return if (!canRecover || anchor.read() != initial.anchor) null else {
        FileChannel.open(root.toPath(), StandardOpenOption.READ).use { it.force(true) }
        if (journal.materializeSealedInitial(initial, gate::commit))
            journal.takeIf { it.read()?.anchor == initial.anchor } else null
    }
}
