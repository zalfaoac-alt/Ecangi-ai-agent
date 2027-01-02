package org.ecangi.agent.iaaa.composio

import org.ecangi.agent.iaaa.composio.AccountRules.Kind
import org.ecangi.agent.iaaa.composio.AccountRules.Rule
import org.ecangi.agent.iaaa.deepmemory.VaultMigration
import org.json.JSONObject

/** Pure: how the owner's choices about his accounts are written, read, and joined when two copies differ. */
internal object AccountRulesText {
    fun encode(rules: Map<String, Rule>): String = JSONObject().also { json ->
        rules.forEach { (id, r) ->
            json.put(id, JSONObject().put("t", r.toolkit).put("l", r.label).put("a", r.alias)
                .put("k", r.kind.name).put("x", r.excluded).apply { if (r.lifted) put("o", true) })
        }
    }.toString()

    /** null = not readable. A missing or strange value of one account is read as the stricter choice. */
    fun parse(text: String): Map<String, Rule>? = if (!VaultMigration.wellFormed(text)) null else runCatching {
        val json = JSONObject(text)
        json.keys().asSequence().associateWith { id ->
            json.optJSONObject(id)?.let { o ->
                val toolkit = o.opt("t") as? String
                val directRoute = directMailbox(id)
                val damagedDirect = directRoute && toolkit != GMAIL
                Rule(if (directRoute) GMAIL else toolkit.orEmpty(), o.optString("l"), o.optString("a"),
                    if (damagedDirect) Kind.WORK else Kind.values().firstOrNull { it.name == o.opt("k") } ?: Kind.WORK,
                    damagedDirect || o.opt("x") != false, !damagedDirect && o.opt("o") == true)
            } ?: AccountRules.CLOSED.copy(toolkit = if (directMailbox(id)) GMAIL else "")
        }
    }.getOrNull()

    private const val GMAIL = "gmail"

    /** Merge legacy domain-case aliases only when the old hashed identity matches the actual saved label.
     *  Conservatively keep the stricter limits; the caller retains both original snapshots before writing. */
    fun canonicalDirect(rules: Map<String, Rule>): Map<String, Rule> {
        val result = linkedMapOf<String, Rule>()
        for ((id, rule) in rules) {
            val canonical = if (directMailbox(id) && rule.toolkit == GMAIL &&
                id == DirectGmailAccount.legacyIdForLabel(rule.label)) DirectGmailAccount.idForLabel(rule.label) ?: id else id
            val previous = result[canonical]
            if (previous == null) result[canonical] = rule
            else {
                val name = if (id == canonical) rule else previous
                result[canonical] = name.copy(kind = maxOf(previous.kind, rule.kind),
                    excluded = previous.excluded || rule.excluded, lifted = previous.lifted && rule.lifted)
            }
        }
        return result
    }

    /**
     * Gmail accounts linked the other way (through Composio, or directly) than [id]. Composio gives no address, so
     * Eagle cannot know whether two entries are one mailbox; it takes them for one.
     */
    fun otherRoute(rules: Map<String, Rule>, id: String, toolkit: String) =
        rules.filter { (other, r) -> toolkit == GMAIL && r.toolkit == GMAIL && directMailbox(other) != directMailbox(id) }

    fun twoRoutes(rules: Map<String, Rule>) = rules.any { (id, r) -> otherRoute(rules, id, r.toolkit).isNotEmpty() }

    /** An account met for the first time takes over the limits he set on the other route. */
    fun firstMet(id: String, toolkit: String, rules: Map<String, Rule>, start: Rule): Rule {
        val others = otherRoute(rules, id, toolkit).values
        return start.copy(kind = maxOf(start.kind, others.maxOfOrNull { it.kind } ?: start.kind),
            excluded = start.excluded || others.any { it.excluded })
    }

    /** [next] for [id]. A limit he adds holds on the other route too; one he lifts is lifted only here. */
    fun changed(rules: Map<String, Rule>, id: String, next: Rule): Map<String, Rule> {
        val before = rules.getValue(id)
        val excludes = next.excluded && !before.excluded
        val works = next.kind > before.kind
        val adds = excludes || works
        val others = otherRoute(rules, id, next.toolkit).mapValues { (_, r) ->
            r.copy(kind = if (works) Kind.WORK else r.kind, excluded = r.excluded || excludes,
                lifted = r.lifted && !adds)
        }
        val lifts = before.excluded && !next.excluded || next.kind < before.kind
        return rules + others + (id to next.copy(lifted = !adds && (before.lifted || lifts)))
    }

    /** Saved before the two routes were taken for one: each takes over the other's limits, unless he lifted them. */
    fun settled(rules: Map<String, Rule>): Map<String, Rule> = rules.mapValues { (id, r) ->
        if (r.lifted) r else firstMet(id, r.toolkit, rules, r)
    }

    /** A lift survives only if all [expected] copies were read and each carries it; else the limits hold. */
    fun confirmLifts(rules: Map<String, Rule>, readable: List<Map<String, Rule>>, expected: Int): Map<String, Rule> =
        rules.mapValues { (id, r) ->
            r.copy(lifted = readable.size == expected && readable.all { it[id]?.lifted == true })
        }

    /** Every account of both; where they differ, excluded and work win. Names come from [a]. */
    fun stricter(a: Map<String, Rule>, b: Map<String, Rule>): Map<String, Rule> = b + a.mapValues { (id, one) ->
        val two = b[id] ?: one
        one.copy(kind = maxOf(one.kind, two.kind), excluded = one.excluded || two.excluded,
            lifted = one.lifted && two.lifted)
    }
}

/** Linked without Composio. */
internal fun directMailbox(id: String) = id.startsWith(DirectGmailAccount.PREFIX)
