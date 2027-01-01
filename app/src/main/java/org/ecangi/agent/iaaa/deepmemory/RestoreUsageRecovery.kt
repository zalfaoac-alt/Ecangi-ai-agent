package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.UsageLedger
import org.json.JSONObject
import java.time.LocalDate

/**
 * Resuming the same owner-selected restore may need to reconstruct the exact usage days that existed before it.
 * Persist only validated numeric counters in the already encrypted checkpoint, not arbitrary ledger fields.
 * A digest-only older checkpoint cannot reconstruct missing values. No quarantine import or replacement.
 */
internal object RestoreUsageRecovery {
    const val FIELD = "usage_recovery"

    private fun rows(value: JSONObject): Map<LocalDate, UsageLedger.Day> =
        checkNotNull(BackupExtras.parse(JSONObject().put("v", 1).put("usage", value))).usage

    fun capture(digests: RestoreDigests, target: JSONObject, ledger: UsageLedger) {
        val portable = ledger.exportSnapshot()
        val snapshot = rows(portable.days)
        target.put("usage_history_incomplete", portable.historyIncomplete)
        val hashes = JSONObject()
        val recovery = JSONObject()
        snapshot.forEach { (day, value) ->
            hashes.put(day.toString(), hash(digests, value))
            recovery.put(day.toString(), JSONObject().put("calls", value.calls).put("input", value.input)
                .put("cached", value.cached).put("output", value.output).put("partial", value.partial))
        }
        target.put("usage", hashes).put(FIELD, recovery)
    }

    /** Called only after an authenticated checkpoint has matched the exact backup being resumed. */
    fun restoreMissing(baseline: MemoryRestoreVerification.Baseline, ledger: UsageLedger): Int {
        if (!baseline.o.has(FIELD)) return 0
        val saved = baseline.o.getJSONObject(FIELD)
        val expected = rows(saved)
        val digests = RestoreDigests.forBaseline(baseline.o)
        val hashes = baseline.map("usage")
        check(expected.keys.map { it.toString() }.toSet() == hashes.keys().asSequence().toSet() &&
            expected.all { (day, value) -> hash(digests, value) == baseline.get("usage", day.toString()) }) {
            "The saved usage recovery values do not match the original restore baseline"
        }
        val present = rows(ledger.exportDays())
        check(expected.all { (day, value) -> present[day]?.let { it == value } != false }) {
            "A local usage day differs from the original restore baseline; nothing overwritten"
        }
        val incomplete = baseline.o.optBoolean("usage_history_incomplete")
        val added = ledger.mergeDays(expected.filterKeys { it !in present }, incomplete)
        check(!incomplete || ledger.exportSnapshot().historyIncomplete) { "Usage history uncertainty did not read back" }
        val readBack = rows(ledger.exportDays())
        check(expected.all { (day, value) -> readBack[day] == value }) { "Usage recovery did not read back" }
        return added
    }

    private fun hash(digests: RestoreDigests, value: UsageLedger.Day) =
        digests.usageHash(value.calls, value.input, value.cached, value.output, value.partial)
}
