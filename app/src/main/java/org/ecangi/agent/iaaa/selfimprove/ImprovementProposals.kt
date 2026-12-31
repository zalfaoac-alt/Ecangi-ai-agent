package org.ecangi.agent.iaaa.selfimprove

import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.StorageRecovery
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * SI v1: the agent turns repeated failures into improvement proposals. It only proposes: the owner
 * approves, rejects or postpones; an approved proposal is copied as a work order for the builder,
 * and the change still goes through tests, CI, the exam and the owner's approval before release.
 * Rules are deterministic (no model call), so a proposal always points at real logged events.
 */
object ImprovementProposals {
    enum class Status { NEW, APPROVED, REJECTED, LATER }

    data class Proposal(
        val id: String, val title: String, val problem: String, val evidence: List<String>,
        val count: Int, val suggestion: String, val risk: String, val touchesSafety: Boolean = false
    )

    const val WINDOW_MS = 14L * 24 * 60 * 60 * 1000
    const val MIN_REPEATS = 3

    /**
     * Until 11 Dec 2026 the source checker also measured instructions and clock questions, so weak-source events
     * logged before this moment describe a faulty metric, not weak answers. They never form a proposal.
     */
    const val SOURCE_METRIC_FIXED_AT = 1_797_033_600_000L // 2026-12-12 00:00 UTC

    fun from(events: List<FailureLog.Event>, now: Long = System.currentTimeMillis(),
        metricFixedAt: Long = SOURCE_METRIC_FIXED_AT): List<Proposal> {
        val recent = events.filter { now - it.time <= WINDOW_MS
            && (it.kind != FailureLog.Kind.LOW_VERIFICATION || it.time >= metricFixedAt) }
        return recent.groupBy { it.kind to it.key }.filter { it.value.size >= MIN_REPEATS }
            .map { (group, list) -> proposal(group.first, group.second, list) }
            .sortedByDescending { it.count }
    }

    private fun proposal(kind: FailureLog.Kind, key: String, list: List<FailureLog.Event>): Proposal {
        val examples = list.takeLast(3).map { it.example }.filter { it.isNotBlank() }
        val id = kind.name + ":" + key
        return when (kind) {
            FailureLog.Kind.TOOL_FAILURE -> Proposal(id, "Tool keeps failing: $key",
                "The tool call '$key' failed ${list.size} times in the last 14 days.", examples, list.size,
                if (key == "screen_tap") "Check the recorded phone-tool reason and whether the screen changed. " +
                    "Distinguish a safety refusal from a failure. Read the current screen before suggesting another action; " +
                    "never automatically repeat a tap whose outcome is unknown."
                else "Find the cause from these examples (blocked site, format, timeout) and handle it: a fallback, " +
                    "a clearer message, or skipping that source.", "Low: limited to this tool's error handling.")
            FailureLog.Kind.PROVIDER_ERROR -> Proposal(id, "AI service errors: $key",
                "The AI service answered with '$key' ${list.size} times in the last 14 days.", examples, list.size,
                "Check the account (balance, key, limits) and the retry/fallback for this error.",
                "Low to medium: affects how requests are retried.")
            FailureLog.Kind.LOW_VERIFICATION -> Proposal(id, "Weakly sourced answers",
                "${list.size} answers were flagged below 60% support among segments counted by the automatic source checker. This is not a measure of overall accuracy.",
                examples, list.size,
                "Review these questions in the exam: add them as scenarios, then improve search or citation rules.",
                "Medium: research prompts and verification rules are shared by all answers.")
            FailureLog.Kind.REVISION_DISCARDED -> Proposal(id, "Revisions made answers worse",
                "The revision round produced a worse answer ${list.size} times and was discarded.", examples, list.size,
                "Make the revision instructions more precise for these cases.",
                "Medium: affects every revised answer.")
        }
    }

    /** The text the owner copies to the builder once he approves. English, like the rest of the code base. */
    fun workOrder(p: Proposal, approvedAt: Long = System.currentTimeMillis()): String = buildString {
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date(approvedAt))
        appendLine("EAGLE improvement proposal (written by the agent, approved by the owner on $date)")
        appendLine("Title: ${p.title}")
        appendLine("Problem: ${p.problem}")
        if (p.evidence.isNotEmpty()) {
            appendLine("Examples:")
            p.evidence.forEach { appendLine("- $it") }
        }
        appendLine("Suggested change: ${p.suggestion}")
        appendLine("Risk: ${p.risk}")
        if (p.touchesSafety) appendLine("WARNING: touches approval or Stop rules; needs a dedicated review.")
        append("Rules: work on a new branch from the approved version only; tests only grow; CI and the exam decide; promotion only with the owner's approval.")
    }

    /** The owner's decisions, kept on the phone. */
    class Decisions(private val file: File) {
        private val lock = StorageRecovery.lockOf(file)

        /** For the screens: what cannot be read is shown as none. */
        fun all(): Map<String, Status> = synchronized(lock) {
            try { readable() } catch (_: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) { emptyMap() }
        }

        /** Throws when they are there but can neither be read nor set aside, so nothing is written over them. */
        private fun readable(): Map<String, Status> {
            val vault = org.ecangi.agent.iaaa.deepmemory.SecureJson
            if (!vault.exists(file)) return emptyMap()
            return try {
                val text = if (vault.isRouted(file)) vault.text(file) ?: return emptyMap() else file.readText()
                val o = JSONObject(text).getJSONObject("decisions")
                o.keys().asSequence().associateWith { Status.valueOf(o.getString(it)) }
            } catch (e: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) {
                throw e   // key unavailable right now
            } catch (_: Exception) {
                if (!vault.setAsideStored(file)) StorageRecovery.keepOrRefuse(file, tr("قرارات التحسين"))
                emptyMap()
            }
        }

        fun set(id: String, status: Status): Unit = synchronized(lock) {
            val o = JSONObject()
            (readable() + (id to status)).forEach { (k, v) -> o.put(k, v.name) }
            save(JSONObject().put("v", 1).put("decisions", o).toString())
        }

        /** For the backup: like [all], but a record that cannot be opened right now throws instead of reading as none. */
        fun strict(): Map<String, Status> = synchronized(lock) {
            val vault = org.ecangi.agent.iaaa.deepmemory.SecureJson
            if (vault.storedBytes(file) == null) return readable()
            val o = JSONObject(vault.text(file) ?: return emptyMap()).getJSONObject("decisions")
            o.keys().asSequence().associateWith { Status.valueOf(o.getString(it)) }
        }

        private fun save(text: String) {
            if (org.ecangi.agent.iaaa.deepmemory.SecureJson.isRouted(file)) org.ecangi.agent.iaaa.deepmemory.SecureJson.write(file, text)
            else StorageRecovery.writeAtomically(file, text)
        }

        /** EAG-014 restore: adds decisions this phone has not made; a decision already here always wins. */
        fun mergeFrom(incoming: Map<String, Status>): Int = synchronized(lock) {
            val mine = readable()
            val add = incoming.filterKeys { it !in mine }
            if (add.isEmpty()) return@synchronized 0
            val o = JSONObject()
            (mine + add).forEach { (k, v) -> o.put(k, v.name) }
            save(JSONObject().put("v", 1).put("decisions", o).toString())
            add.size
        }

        /** Proposals the owner has not rejected, with their current status. */
        fun visible(proposals: List<Proposal>): List<Pair<Proposal, Status>> {
            val decided = all()
            return proposals.map { it to (decided[it.id] ?: Status.NEW) }.filter { it.second != Status.REJECTED }
        }
    }
}
