package org.ecangi.agent.iaaa.improve

import java.security.MessageDigest

/** Trusted integration authenticates outside the candidate/search engine. No default allow. */
internal fun interface HistoryApproval {
    fun verifies(reviewer: String, decisionDigest: String, proof: String): Boolean
}

private const val HASH_LENGTH = 64
private const val MAX_MANIFEST_LENGTH = 130000
private const val MAX_ENTRIES = 10000
private const val BYTE_MASK = 255

/** Immutable ledger projection, not a production settings writer. Retain anchor independently. */
internal class ImprovementHistory private constructor(private val chain: List<Entry>) {
    enum class Kind { INITIAL, RESERVED, PROPOSED, ACCEPTED, ROLLBACK, REJECTED, DECLINED }
    data class Anchor(val count: Int, val head: String)
    data class Entry(
        val kind: Kind, val parent: String, val timestamp: Long, val settings: StrategySettings?,
        val evidence: String, val actor: String, val target: String, val hash: String,
        val trainingManifest: String? = null
    )

    val records: List<Entry> get() = chain.toList()
    val anchor: Anchor get() = Anchor(chain.size, chain.last().hash)

    fun active(): StrategySettings = requireNotNull(chain.last { it.kind in activeKinds }.settings)

    val hasLegacyReservations: Boolean get() = chain.any { it.kind == Kind.RESERVED && it.trainingManifest == null }

    fun reserveTasks(taskDigests: Set<String>, at: Long, protocolDigest: String = "",
                     trainingDigests: Set<String> = emptySet()): ImprovementHistory? {
        val holdout = taskDigests.sorted().joinToString("|")
        val training = trainingDigests.sorted().joinToString("|")
        val used = chain.filter { it.kind == Kind.RESERVED }.flatMap {
            it.evidence.split('|') + it.trainingManifest.orEmpty().split('|')
        }.toSet()
        val available = validManifest(holdout) && validTraining(training) &&
            taskDigests.none { it in used || it in trainingDigests }
        val ready = !hasLegacyReservations && chain.last().kind != Kind.PROPOSED && validProtocol(protocolDigest)
        if (!available || !ready) return null
        return append(Entry(Kind.RESERVED, anchor.head, at, null, holdout, "", protocolDigest, "", training))
    }

    fun propose(candidate: StrategySettings, reportDigest: String, author: String, at: Long): ImprovementHistory? {
        if (chain.last().kind != Kind.RESERVED || !validHash(reportDigest) || !validActor(author)) return null
        return append(Entry(Kind.PROPOSED, anchor.head, at, candidate, reportDigest, author, anchor.head, ""))
    }

    fun reject(reportDigest: String, at: Long): ImprovementHistory? {
        if (chain.last().kind != Kind.RESERVED || !validHash(reportDigest)) return null
        return append(Entry(Kind.REJECTED, anchor.head, at, null, reportDigest, "", anchor.head, ""))
    }

    fun accept(reviewer: String, proof: String, authority: HistoryApproval, at: Long): ImprovementHistory? {
        val proposal = chain.last()
        if (!independentReviewer(proposal, reviewer) || !authority.verifies(reviewer, proposal.hash, proof)) {
            return null
        }
        return append(Entry(Kind.ACCEPTED, anchor.head, at, proposal.settings,
            proposal.evidence, reviewer, proposal.hash, ""))
    }

    fun decline(reviewer: String, proof: String, authority: HistoryApproval, at: Long): ImprovementHistory? {
        val proposal = chain.last()
        if (!independentReviewer(proposal, reviewer) || !authority.verifies(reviewer, declineDigest(), proof)) {
            return null
        }
        return append(Entry(Kind.DECLINED, anchor.head, at, null, declineDigest(), reviewer, proposal.hash, ""))
    }

    fun rollback(target: String, reviewer: String, proof: String,
                 authority: HistoryApproval, at: Long): ImprovementHistory? {
        val row = chain.firstOrNull { it.hash == target && it.kind in activeKinds }
        val permitted = row != null && validActor(reviewer) &&
            authority.verifies(reviewer, rollbackDigest(target), proof)
        return if (permitted) append(Entry(Kind.ROLLBACK, anchor.head, at, row?.settings,
            rollbackDigest(target), reviewer, target, "")) else null
    }

    private fun append(entry: Entry): ImprovementHistory? {
        if (entry.timestamp < chain.last().timestamp || chain.size >= MAX_ENTRIES) return null
        return ImprovementHistory(chain + entry.copy(hash = hash(entry)))
    }

    companion object {
        fun initialize(initial: StrategySettings): ImprovementHistory {
            val row = Entry(Kind.INITIAL, genesis, 0, initial, "", "", "", "")
            return ImprovementHistory(listOf(row.copy(hash = hash(row))))
        }

        fun restore(records: List<Entry>, expected: Anchor): ImprovementHistory? {
            val copy = records.toList()
            val validSize = copy.size in 1..MAX_ENTRIES && copy.size == expected.count
            if (!validSize || copy.last().hash != expected.head) return null
            return if (HistoryReplay().verify(copy)) ImprovementHistory(copy) else null
        }

        internal fun digest(vararg fields: String): String = digestFields(fields.asList())

        internal fun digestFields(fields: List<String>): String {
            val md = MessageDigest.getInstance("SHA-256")
            fields.forEach { field ->
                val bytes = field.toByteArray(Charsets.UTF_8)
                md.update("${bytes.size}:".toByteArray(Charsets.US_ASCII))
                md.update(bytes)
            }
            return md.digest().joinToString("") { "%02x".format(it.toInt() and BYTE_MASK) }
        }
    }
}

internal fun ImprovementHistory.reserve(holdoutDigest: String, at: Long): ImprovementHistory? =
    reserveTasks(setOf(holdoutDigest), at)
internal fun ImprovementHistory.declineDigest(): String = ImprovementHistory.digest("decline", anchor.head)
internal fun ImprovementHistory.rollbackDigest(target: String): String =
    ImprovementHistory.digest("rollback", anchor.head, target)

private val genesis = "0".repeat(HASH_LENGTH)
private val activeKinds = setOf(ImprovementHistory.Kind.INITIAL, ImprovementHistory.Kind.ACCEPTED,
    ImprovementHistory.Kind.ROLLBACK)
private fun validHash(value: String) = value.length == HASH_LENGTH && value.all { it in '0'..'9' || it in 'a'..'f' }
private fun validProtocol(value: String) = value.isEmpty() || validHash(value)
private fun validActor(value: String) = value.matches(Regex("[a-z0-9_-]{1,40}"))
private fun validManifest(value: String): Boolean {
    if (value.isEmpty() || value.length > MAX_MANIFEST_LENGTH) return false
    val hashes = value.split('|')
    return hashes.size in 1..MAX_CASES && hashes.all(::validHash) && hashes == hashes.distinct().sorted()
}
private fun validTraining(value: String) = value.isEmpty() || validManifest(value)
private fun independentReviewer(proposal: ImprovementHistory.Entry, reviewer: String) =
    proposal.kind == ImprovementHistory.Kind.PROPOSED && validActor(reviewer) && reviewer != proposal.actor

private fun hash(row: ImprovementHistory.Entry): String {
    val value = row.settings?.let { "${it.paths},${it.retrievalDepth},${it.reviewThreshold}" }.orEmpty()
    val fields = listOf(row.kind.name, row.parent, row.timestamp.toString(), value,
        row.evidence, row.actor, row.target)
    // Preserve the original anchor for legacy records; current reservations bind both roles.
    return if (row.trainingManifest == null) ImprovementHistory.digestFields(listOf("P16-HISTORY-V1") + fields)
        else ImprovementHistory.digestFields(listOf("P16-HISTORY-V2") + fields + row.trainingManifest)
}

private class HistoryReplay {
    private val seen = mutableMapOf<String, ImprovementHistory.Entry>()
    private val used = mutableSetOf<String>()
    private var legacy = false
    private var previous: ImprovementHistory.Entry? = null

    fun verify(records: List<ImprovementHistory.Entry>): Boolean = records.all { row ->
        val parent = previous
        val linked = row.parent == (parent?.hash ?: genesis) && row.timestamp >= (parent?.timestamp ?: 0)
        val authentic = row.hash == hash(row) && row.hash !in seen &&
            (row.kind == ImprovementHistory.Kind.RESERVED || row.trainingManifest == null)
        if (!linked || !authentic || !transition(row, parent)) false
        else {
            seen[row.hash] = row
            previous = row
            true
        }
    }

    private fun transition(row: ImprovementHistory.Entry, parent: ImprovementHistory.Entry?): Boolean =
        when (row.kind) {
            ImprovementHistory.Kind.INITIAL -> initial(row, parent)
            ImprovementHistory.Kind.RESERVED -> reserve(row, parent)
            ImprovementHistory.Kind.PROPOSED -> proposal(row, parent)
            ImprovementHistory.Kind.REJECTED -> rejected(row, parent)
            ImprovementHistory.Kind.ACCEPTED -> reviewed(row, parent, true)
            ImprovementHistory.Kind.DECLINED -> reviewed(row, parent, false)
            ImprovementHistory.Kind.ROLLBACK -> rollback(row, parent)
        }

    private fun initial(row: ImprovementHistory.Entry, parent: ImprovementHistory.Entry?): Boolean {
        val started = parent == null && row.settings != null && row.timestamp == 0L
        return started && row.evidence.isEmpty() && blankActorTarget(row)
    }

    private fun reserve(row: ImprovementHistory.Entry, parent: ImprovementHistory.Entry?): Boolean {
        val allowed = parent != null && parent.kind != ImprovementHistory.Kind.PROPOSED && row.settings == null
        val holdout = row.evidence.split('|')
        val training = row.trainingManifest
        val fresh = validManifest(row.evidence) && holdout.none { it in used }
        val bound = row.actor.isEmpty() && validProtocol(row.target)
        val trainingHashes = training?.split('|')?.toSet().orEmpty()
        val disjoint = holdout.none { it in trainingHashes }
        val validTrainingRole = training == null || (!legacy && validTraining(training))
        val validRoles = disjoint && validTrainingRole
        val valid = allowed && fresh && bound
        if (!valid || !validRoles) return false
        if (training == null) legacy = true else used.addAll(trainingHashes)
        used.addAll(holdout)
        return true
    }

    private fun proposal(row: ImprovementHistory.Entry, parent: ImprovementHistory.Entry?): Boolean {
        val linked = parent?.kind == ImprovementHistory.Kind.RESERVED && row.target == parent.hash
        return linked && row.settings != null && validHash(row.evidence) && validActor(row.actor)
    }

    private fun rejected(row: ImprovementHistory.Entry, parent: ImprovementHistory.Entry?): Boolean {
        val linked = parent?.kind == ImprovementHistory.Kind.RESERVED && row.target == parent.hash
        return linked && row.settings == null && validHash(row.evidence) && row.actor.isEmpty()
    }

    private fun reviewed(row: ImprovementHistory.Entry, parent: ImprovementHistory.Entry?, accept: Boolean): Boolean {
        if (parent == null || !independentReviewer(parent, row.actor) || row.target != parent.hash) return false
        return if (accept) row.settings == parent.settings && row.evidence == parent.evidence
        else row.settings == null && row.evidence == ImprovementHistory.digest("decline", parent.hash)
    }

    private fun rollback(row: ImprovementHistory.Entry, parent: ImprovementHistory.Entry?): Boolean {
        val authentic = parent != null && row.evidence == ImprovementHistory.digest("rollback", parent.hash, row.target)
        val matching = seen[row.target]?.let { it.kind in activeKinds && row.settings == it.settings } == true
        return authentic && matching && validActor(row.actor)
    }

    private fun blankActorTarget(row: ImprovementHistory.Entry) = row.actor.isEmpty() && row.target.isEmpty()
}
