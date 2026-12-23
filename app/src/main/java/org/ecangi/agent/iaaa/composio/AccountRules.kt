package org.ecangi.agent.iaaa.composio

import android.content.Context
import org.json.JSONObject

/**
 * The owner's own choices about each linked account (mail or any other app), kept on this phone only:
 * a name he gave it, whether it is a work account, and whether Eagle must leave it alone.
 *
 * - An excluded account is removed from every account list before Eagle can pick it, so no read or action can touch it.
 * - A work account never runs silently: every use shows the approval card with its name, even a read and even when a
 *   single account would otherwise be used without asking, and it is never remembered.
 * - An account appears here the first time Eagle meets it, so a new account is neutral until the owner decides.
 */
internal object AccountRules {
    enum class Kind { PERSONAL, WORK }

    data class Rule(
        val toolkit: String = "",
        val label: String = "",
        val alias: String = "",
        val kind: Kind = Kind.PERSONAL,
        val excluded: Boolean = false
    ) {
        /** What the owner sees: his own name for the account, else the provider's label. */
        val shownName: String get() = alias.ifBlank { label }
    }

    interface Persistence {
        fun read(): String?
        fun write(text: String)
    }

    const val MAX_ALIAS = 40
    private const val PREFS = "eagle_accounts"
    private const val KEY = "rules"

    private var persistence: Persistence = object : Persistence {
        private var text: String? = null
        override fun read() = text
        override fun write(text: String) { this.text = text }
    }
    private var cache: Map<String, Rule>? = null

    /** Keeps the rules in this app's private preferences. */
    @Synchronized fun install(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        persistence = object : Persistence {
            override fun read() = prefs.getString(KEY, null)
            override fun write(text: String) { prefs.edit().putString(KEY, text).apply() }
        }
        cache = null
    }

    /** For tests: where the rules are kept. */
    @Synchronized internal fun use(store: Persistence) {
        persistence = store
        cache = null
    }

    @Synchronized fun all(): Map<String, Rule> = cache ?: parse(persistence.read()).also { cache = it }

    /**
     * Records the accounts seen for [toolkit], drops the excluded ones, and shows the owner's names. The accounts the
     * provider listed are all that exist: a rule never adds an account.
     */
    @Synchronized fun visible(
        toolkit: String,
        accounts: List<ComposioClient.Account>
    ): List<ComposioClient.Account> {
        val known = all()
        val seen = accounts.associate { it.id to (known[it.id] ?: Rule()).copy(toolkit = toolkit, label = it.label) }
        if (seen.any { (id, rule) -> known[id] != rule }) save(known + seen)
        return accounts.filterNot { seen.getValue(it.id).excluded }
            .map { ComposioClient.Account(it.id, seen.getValue(it.id).shownName) }
    }

    /** True when using [accountId] must always be approved by the owner (a work account). */
    @Synchronized fun needsApproval(accountId: String?): Boolean =
        accountId != null && all()[accountId]?.kind == Kind.WORK

    @Synchronized fun update(accountId: String, change: (Rule) -> Rule) {
        val current = all()[accountId] ?: return
        val edited = change(current)
        val next = edited.copy(alias = edited.alias.filterNot(Char::isISOControl).trim().take(MAX_ALIAS))
        if (next != current) save(all() + (accountId to next))
    }

    private fun save(rules: Map<String, Rule>) {
        cache = rules
        persistence.write(JSONObject().also { json ->
            rules.forEach { (id, r) ->
                json.put(id, JSONObject().put("t", r.toolkit).put("l", r.label).put("a", r.alias)
                    .put("k", r.kind.name).put("x", r.excluded))
            }
        }.toString())
    }

    internal fun parse(text: String?): Map<String, Rule> = runCatching {
        val json = JSONObject(text ?: return@runCatching emptyMap())
        json.keys().asSequence().associateWith { id ->
            val o = json.getJSONObject(id)
            Rule(o.optString("t"), o.optString("l"), o.optString("a"),
                Kind.values().firstOrNull { it.name == o.optString("k") } ?: Kind.PERSONAL, o.optBoolean("x"))
        }
    }.getOrDefault(emptyMap())
}
