package org.ecangi.agent.iaaa.orchestra

import org.json.JSONObject

/**
 * The steps proposed in one request and how each one ended. A step is closed by a success, by the owner's refusal, by
 * an unknown outcome, or by anything not known to be harmless; a closed step never gets a replacement, also after a
 * new search for the same thing.
 */
internal class OrchestraPlan {
    private class Step(val need: String, val picks: List<ToolPicker.Pick>, var closed: Boolean)

    private var steps: List<Step> = emptyList()
    private val used = mutableSetOf<String>()
    private val closedNeeds = mutableSetOf<String>()
    private val finalKeys = mutableSetOf<String>()
    /** The step the model opened last for a tool, when the same tool was proposed for several steps. */
    private val chosen = mutableMapOf<String, Int>()

    @Synchronized fun remember(needs: List<String>, picks: List<List<ToolPicker.Pick>>) {
        chosen.clear()
        steps = needs.zip(picks).map { (need, row) ->
            Step(need, row, need.lowercase() in closedNeeds || row.any { it.option.key in finalKeys })
        }
    }

    /** "2.1" = the first option of step 2. Reading it also says which step the next call of that tool is for. */
    @Synchronized fun option(ref: String): ToolOption? {
        val parts = ref.split('.').map { it.toIntOrNull() ?: 0 }
        val step = (parts.firstOrNull() ?: 0) - 1
        val found = steps.getOrNull(step)?.picks?.getOrNull((parts.getOrNull(1) ?: 0) - 1)?.option
        return found?.takeIf { parts.size == 2 }?.also { chosen[it.key] = step }
    }

    /** What to add to the receipt of this call, or null. */
    @Synchronized fun settle(outcome: ToolOutcome): Pair<String, JSONObject>? {
        val hits = steps.indices.filter { i -> steps[i].picks.any { serves(it.option, outcome) } }
        val target = chosen[outcome.key]?.takeIf { it in hits } ?: hits.singleOrNull()
        return when (outcome.verdict) {
            ToolOutcome.Verdict.CORRECTABLE -> null
            ToolOutcome.Verdict.REPLACEABLE -> {
                used += outcome.key
                // The same tool proposed for two steps and no sign which one this was: nothing is guessed.
                target?.takeIf { !steps[it].closed }?.let { replacement(it, outcome.key) }
            }
            else -> {
                if (outcome.verdict == ToolOutcome.Verdict.FINAL) finalKeys += outcome.key
                (target?.let(::listOf) ?: hits).forEach {
                    steps[it].closed = true
                    closedNeeds += steps[it].need.lowercase()
                }
                null
            }
        }
    }

    private fun serves(option: ToolOption, outcome: ToolOutcome): Boolean {
        val contract = option.call.optJSONObject("arguments")?.optString("contract").orEmpty()
        return option.key == outcome.key && contract == outcome.contract
    }

    private fun replacement(step: Int, failed: String): Pair<String, JSONObject>? {
        val row = steps[step].picks
        val origin = row.first { it.option.key == failed }.option.origin
        val left = row.withIndex().filter { (_, p) ->
            p.serves && p.option.key !in used && p.option.readiness != Readiness.LEAD_ONLY
        }
        val sure = left.filter { it.value.confirmed }
        val next = sure.firstOrNull { it.value.option.origin != origin } ?: sure.firstOrNull() ?: left.firstOrNull()
        return next?.let { (place, pick) ->
            val field = if (pick.confirmed) "next_option" else "unconfirmed_option"
            field to JSONObject().put("ref", "${step + 1}.${place + 1}").put("call", pick.option.call)
                .put("note", CHANGED_NOTHING + if (pick.confirmed) SAME_STEP else CHECK_FIRST)
        }
    }

    companion object {
        private const val CHANGED_NOTHING = "The failed call changed nothing. "
        private const val SAME_STEP = "This tool fits the same step: read its input with tool_details, then call it. " +
            "Its own approval still applies. Tell the owner you switched."
        private const val CHECK_FIRST = "This tool is NOT confirmed to do the same thing: read it with tool_details " +
            "and use it only if it really does. Its own approval still applies."
    }
}
