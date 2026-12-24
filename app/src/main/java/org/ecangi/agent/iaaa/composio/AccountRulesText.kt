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
                .put("k", r.kind.name).put("x", r.excluded))
        }
    }.toString()

    /** null = not readable. A missing or strange value of one account is read as the stricter choice. */
    fun parse(text: String): Map<String, Rule>? = if (!VaultMigration.wellFormed(text)) null else runCatching {
        val json = JSONObject(text)
        json.keys().asSequence().associateWith { id ->
            json.optJSONObject(id)?.let { o ->
                Rule(o.optString("t"), o.optString("l"), o.optString("a"),
                    Kind.values().firstOrNull { it.name == o.opt("k") } ?: Kind.WORK, o.opt("x") != false)
            } ?: AccountRules.CLOSED
        }
    }.getOrNull()

    /** Every account of both; where they differ, excluded and work win. Names come from [a]. */
    fun stricter(a: Map<String, Rule>, b: Map<String, Rule>): Map<String, Rule> = b + a.mapValues { (id, one) ->
        val two = b[id] ?: one
        one.copy(kind = maxOf(one.kind, two.kind), excluded = one.excluded || two.excluded)
    }
}
