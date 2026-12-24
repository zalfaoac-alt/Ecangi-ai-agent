package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.learning.ExperienceCodec
import org.ecangi.agent.iaaa.learning.ExperienceState
import org.ecangi.agent.iaaa.selfimprove.ImprovementProposals
import org.json.JSONObject

/**
 * The improvement decisions and the learning records as one flat list, so a restore checks the learning section with
 * the same rule as the decisions: added when absent, joined with what is already here, reported when missing.
 */
internal fun decided(
    decisions: Map<String, ImprovementProposals.Status>, learning: ExperienceState
): Map<String, String> = decisions.mapValues { it.value.name } + ExperienceCodec.rows(learning)

internal fun BackupExtras.Stores.decided() = decided(decisions.strict(), learning.load())
internal fun BackupExtras.Parsed.decided() = decided(decisions, learning)

internal fun BackupExtras.Stores.learnedNow(): JSONObject = ExperienceCodec.encode(learning.load())

/** The baseline's copy of the learning records: counts and names of observations only, no text of his. */
internal const val LEARNED = "learned"

/**
 * Every row of this backup as it must stand after a restore over what [before] recorded. A checkpoint of an older
 * version has no learning records; then [now] must already hold everything the backup brings.
 */
internal fun BackupExtras.Parsed.decidedAfter(before: JSONObject, now: ExperienceState): Map<String, String> {
    val was = before.optJSONObject("decisions") ?: JSONObject()
    val here = before.optJSONObject(LEARNED)?.let(ExperienceCodec::decode) ?: now
    val both = ExperienceCodec.rows(here.join(learning))
    return decided().mapValues { (k, v) -> both[k] ?: if (was.has(k)) was.getString(k) else v }
}
