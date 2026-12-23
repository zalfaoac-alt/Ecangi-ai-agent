package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.learning.ExperienceCodec
import org.ecangi.agent.iaaa.learning.ExperienceState
import org.ecangi.agent.iaaa.selfimprove.ImprovementProposals

/**
 * The improvement decisions and the learning records as one flat list, so a restore checks the learning section with
 * the same rule as the decisions: added when absent, kept when already here (of a count, the higher), reported when
 * missing.
 */
internal fun decided(
    decisions: Map<String, ImprovementProposals.Status>, learning: ExperienceState
): Map<String, String> = decisions.mapValues { it.value.name } + ExperienceCodec.rows(learning)

internal fun BackupExtras.Stores.decided() = decided(decisions.strict(), learning.load())
internal fun BackupExtras.Parsed.decided() = decided(decisions, learning)

/** What one row must say after a restore when [before] was already here. */
internal fun kept(name: String, before: String, incoming: String) = ExperienceCodec.joined(name, before, incoming)
