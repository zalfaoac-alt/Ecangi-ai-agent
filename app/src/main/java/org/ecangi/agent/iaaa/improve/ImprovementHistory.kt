package org.ecangi.agent.iaaa.improve

import java.security.MessageDigest

/** Trusted integration must provide authentication outside the candidate/search engine. No default allow. */
internal fun interface HistoryApproval {
    fun verifies(reviewer: String, decisionDigest: String, proof: String): Boolean
}

/** Immutable ledger projection, not a production settings writer. The anchor must be retained independently. */
internal class ImprovementHistory private constructor(private val chain: List<Entry>) {
    enum class Kind { INITIAL, RESERVED, PROPOSED, ACCEPTED, ROLLBACK, REJECTED }
    data class Anchor(val count: Int, val head: String)
    data class Entry(
        val kind: Kind, val parent: String, val timestamp: Long, val settings: StrategySettings?,
        val evidence: String, val actor: String, val target: String, val hash: String
    )

    val records: List<Entry> get() = chain.toList()
    val anchor: Anchor get() = Anchor(chain.size, chain.last().hash)

    fun active(): StrategySettings = requireNotNull(chain.last { it.kind in setOf(Kind.INITIAL, Kind.ACCEPTED, Kind.ROLLBACK) }.settings)

    fun reserve(holdoutDigest: String, at: Long): ImprovementHistory? = reserveTasks(setOf(holdoutDigest), at)

    fun reserveTasks(taskDigests: Set<String>, at: Long): ImprovementHistory? {
        val manifest = taskDigests.sorted().joinToString("|")
        val used = chain.filter { it.kind == Kind.RESERVED }.flatMap { it.evidence.split('|') }.toSet()
        if (!validManifest(manifest) || taskDigests.any { it in used } || chain.last().kind == Kind.PROPOSED) return null
        return append(Kind.RESERVED, null, manifest, "", "", at)
    }

    fun propose(candidate: StrategySettings, reportDigest: String, author: String, at: Long): ImprovementHistory? {
        if (chain.last().kind != Kind.RESERVED || !validHash(reportDigest) || !validActor(author)) return null
        return append(Kind.PROPOSED, candidate, reportDigest, author, chain.last().hash, at)
    }

    fun reject(reportDigest: String, at: Long): ImprovementHistory? {
        if (chain.last().kind != Kind.RESERVED || !validHash(reportDigest)) return null
        return append(Kind.REJECTED, null, reportDigest, "", chain.last().hash, at)
    }

    fun accept(reviewer: String, proof: String, authority: HistoryApproval, at: Long): ImprovementHistory? {
        val proposal = chain.last()
        if (proposal.kind != Kind.PROPOSED || !validActor(reviewer) || reviewer == proposal.actor ||
            !authority.verifies(reviewer, proposal.hash, proof)) return null
        return append(Kind.ACCEPTED, proposal.settings, proposal.evidence, reviewer, proposal.hash, at)
    }

    fun rollbackDigest(target: String): String = digest("rollback", anchor.head, target)

    fun rollback(target: String, reviewer: String, proof: String, authority: HistoryApproval, at: Long): ImprovementHistory? {
        val row = chain.firstOrNull { it.hash == target && it.kind in setOf(Kind.INITIAL, Kind.ACCEPTED, Kind.ROLLBACK) }
            ?: return null
        if (!validActor(reviewer) || !authority.verifies(reviewer, rollbackDigest(target), proof)) return null
        return append(Kind.ROLLBACK, row.settings, rollbackDigest(target), reviewer, target, at)
    }

    private fun append(kind: Kind, settings: StrategySettings?, evidence: String, actor: String, target: String,
                       at: Long): ImprovementHistory? {
        if (at < chain.last().timestamp || chain.size >= MAX_ENTRIES) return null
        val entry = entry(kind, anchor.head, at, settings, evidence, actor, target)
        return ImprovementHistory(chain + entry)
    }

    companion object {
        private const val MAX_ENTRIES = 10000
        private val genesis = "0".repeat(64)
        private fun validHash(value: String) = value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }
        private fun validManifest(value: String): Boolean {
            if (value.isEmpty() || value.length > 130000) return false
            val hashes = value.split('|')
            return hashes.size in 1..2000 && hashes.all(::validHash) && hashes == hashes.distinct().sorted()
        }
        private fun validActor(value: String) = value.matches(Regex("[a-z0-9_-]{1,40}"))

        fun initialize(initial: StrategySettings): ImprovementHistory =
            ImprovementHistory(listOf(entry(Kind.INITIAL, genesis, 0, initial, "", "", "")))

        fun restore(records: List<Entry>, expected: Anchor): ImprovementHistory? {
            val copy = records.toList()
            if (copy.size !in 1..MAX_ENTRIES || copy.size != expected.count || copy.last().hash != expected.head) return null
            val seen = mutableMapOf<String, Entry>()
            val reserved = mutableSetOf<String>()
            var previous: Entry? = null
            for (row in copy) {
                val parent = previous
                if (row.parent != (parent?.hash ?: genesis) || row.timestamp < (parent?.timestamp ?: 0) ||
                    row.hash != entry(row.kind, row.parent, row.timestamp, row.settings, row.evidence, row.actor, row.target).hash ||
                    row.hash in seen) return null
                val valid = when (row.kind) {
                    Kind.INITIAL -> parent == null && row.settings != null && row.timestamp == 0L &&
                        row.evidence.isEmpty() && row.actor.isEmpty() && row.target.isEmpty()
                    Kind.RESERVED -> parent != null && parent.kind != Kind.PROPOSED && row.settings == null &&
                        validManifest(row.evidence) && row.evidence.split('|').none { it in reserved } &&
                        reserved.addAll(row.evidence.split('|')) && row.actor.isEmpty() && row.target.isEmpty()
                    Kind.PROPOSED -> parent?.kind == Kind.RESERVED && row.settings != null && validHash(row.evidence) &&
                        validActor(row.actor) && row.target == parent.hash
                    Kind.REJECTED -> parent?.kind == Kind.RESERVED && row.settings == null && validHash(row.evidence) &&
                        row.actor.isEmpty() && row.target == parent.hash
                    Kind.ACCEPTED -> parent?.kind == Kind.PROPOSED && row.settings == parent.settings &&
                        row.evidence == parent.evidence && validActor(row.actor) && row.actor != parent.actor &&
                        row.target == parent.hash
                    Kind.ROLLBACK -> parent != null && validActor(row.actor) && row.evidence == digest("rollback", parent.hash, row.target) &&
                        seen[row.target]?.let { it.kind in setOf(Kind.INITIAL, Kind.ACCEPTED, Kind.ROLLBACK) && row.settings == it.settings } == true
                }
                if (!valid) return null
                seen[row.hash] = row
                previous = row
            }
            return ImprovementHistory(copy)
        }

        private fun entry(kind: Kind, parent: String, at: Long, settings: StrategySettings?, evidence: String,
                          actor: String, target: String): Entry {
            val value = settings?.let { "${it.paths},${it.retrievalDepth},${it.reviewThreshold}" }.orEmpty()
            return Entry(kind, parent, at, settings, evidence, actor, target,
                digest("P16-HISTORY-V1", kind.name, parent, at.toString(), value, evidence, actor, target))
        }

        internal fun digest(vararg fields: String): String {
            val md = MessageDigest.getInstance("SHA-256")
            fields.forEach { field ->
                val bytes = field.toByteArray(Charsets.UTF_8)
                md.update("${bytes.size}:".toByteArray(Charsets.US_ASCII))
                md.update(bytes)
            }
            return md.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        }
    }
}
