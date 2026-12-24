package org.ecangi.agent.iaaa.composio

import android.content.Context
import android.content.SharedPreferences
import org.ecangi.agent.iaaa.StorageRecovery

/**
 * The owner's own choices about each linked account (mail or any other app), kept on this phone only:
 * a name he gave it, whether it is a work account, and whether Eagle must leave it alone.
 *
 * - An excluded account is removed from every account list before Eagle can pick it, so no read or action can touch it.
 * - A work account never runs silently: every use shows the approval card with its name, even a read and even when a
 *   single account would otherwise be used without asking, and it is never remembered.
 * - An account appears here the first time Eagle meets it, so a new account is neutral until the owner decides.
 * - One mailbox can be linked twice, through Composio and directly. A limit he sets on one route holds on the other.
 * - Choices that cannot be read are never "no choices": the second copy is used, and without one every account stays
 *   excluded and needs approval until he allows it again in the accounts screen. A limit he lifted counts only when
 *   both copies are readable and both carry the lift; otherwise the lift is dropped and the limit holds. Of two copies that differ (a save that
 *   reached only one of them) the stricter choice holds for each account.
 */
internal object AccountRules {
    enum class Kind { PERSONAL, WORK }

    data class Rule(
        val toolkit: String = "",
        val label: String = "",
        val alias: String = "",
        val kind: Kind = Kind.PERSONAL,
        val excluded: Boolean = false,
        /** He lifted a limit on this very account; the other route's limits do not come back to it by themselves. */
        val lifted: Boolean = false
    ) {
        /** What the owner sees: his own name for the account, else the provider's label. */
        val shownName: String get() = alias.ifBlank { label }

        fun sameLimits(other: Rule) = kind == other.kind && excluded == other.excluded
    }

    interface Persistence {
        fun read(): String?
        fun write(text: String)
        /** The same text kept a second time, apart from the first. */
        fun spare(): String? = null
        /** true = what was written is on disk everywhere and survives the end of the app. */
        fun flush(): Boolean = true
        /** Keeps both texts as they are, before two that differ are replaced by one. */
        fun keepDiffering() = Unit
        /** Keeps text that could not be read; from then on [lost] is true. */
        fun keepLost(text: String) = Unit
        fun lost(): Boolean = false
    }

    const val MAX_ALIAS = 40
    /** For an account whose choice is not known although there was one. */
    val CLOSED = Rule(kind = Kind.WORK, excluded = true)
    private const val PREFS = "eagle_accounts"
    private const val COPY = "eagle_accounts_copy"

    private var persistence: Persistence = object : Persistence {
        private var text: String? = null
        override fun read() = text
        override fun write(text: String) { this.text = text }
    }
    private var cache: Map<String, Rule>? = null
    /** What holds for an account without a choice of his. */
    private var unknown = Rule()
    private var unsaved = false

    /** Keeps the rules in this app's private preferences. */
    @Synchronized fun install(context: Context) {
        val app = context.applicationContext
        use(AccountRulesStore(app.getSharedPreferences(PREFS, Context.MODE_PRIVATE),
            app.getSharedPreferences(COPY, Context.MODE_PRIVATE)))
    }

    /** Where the rules are kept. */
    @Synchronized internal fun use(store: Persistence) {
        persistence = store
        cache = null
        unsaved = false
    }

    @Synchronized fun all(): Map<String, Rule> = cache ?: load().also { cache = it }

    private fun load(): Map<String, Rule> {
        val kept = listOf(persistence.read(), persistence.spare())
        val readable = kept.mapNotNull { it?.let(AccountRulesText::parse) }
        val stricter = readable.reduceOrNull(AccountRulesText::stricter)
        // A lift he made counts only when both copies were read and both carry it; any doubt closes it again.
        val joined = stricter?.let { AccountRulesText.confirmLifts(it, readable, kept.size) }
        val good = joined?.let(AccountRulesText::settled)
        if (good != null) {
            if (kept.distinct().size > 1 || good != joined || stricter != joined) {
                persistence.keepDiffering()
                persistence.write(AccountRulesText.encode(good))
            }
            if (good != joined) StorageRecovery.report("Gmail is linked in two ways, maybe the same mailbox. " +
                "The limits you set on one now hold for both, until you allow it in the linked accounts screen.")
            if (stricter.orEmpty().any { (id, r) -> r.lifted && joined?.get(id)?.lifted != true }) StorageRecovery.report(
                "Your choice to lift a limit on a linked account could not be confirmed in both saved copies, so the " +
                    "limit is back in force until you allow it again in the linked accounts screen.")
            if (joined.any { (id, rule) -> readable.any { it[id]?.sameLimits(rule) == false } }) StorageRecovery.report(
                "Two saved versions of your choices about linked accounts differed. The stricter one is in force.")
        } else if (kept.any { it != null }) {
            persistence.keepLost(kept.filterNotNull().first())
            StorageRecovery.report("The choices about linked accounts could not be read. They were kept, and every " +
                "account stays excluded until you allow it again in the linked accounts screen.")
        }
        val lost = persistence.lost() || good == null && kept.any { it != null }
        unknown = if (lost) CLOSED else Rule()
        return good.orEmpty()
    }

    /**
     * Records the accounts seen for [toolkit], drops the excluded ones, and shows the owner's names. The accounts the
     * provider listed are all that exist: a rule never adds an account.
     */
    @Synchronized fun visible(
        toolkit: String,
        accounts: List<ComposioClient.Account>
    ): List<ComposioClient.Account> {
        val known = all()
        val seen = accounts.associate {
            val rule = known[it.id] ?: AccountRulesText.firstMet(it.id, toolkit, known, unknown)
            it.id to rule.copy(toolkit = toolkit, label = it.label)
        }
        if (seen.any { (id, rule) -> known[id] != rule }) save(known + seen)
        return accounts.filterNot { seen.getValue(it.id).excluded }
            .map { ComposioClient.Account(it.id, seen.getValue(it.id).shownName) }
    }

    /** True when using [accountId] must always be approved by the owner (a work account). */
    @Synchronized fun needsApproval(accountId: String?): Boolean =
        accountId != null && (all()[accountId] ?: unknown).kind == Kind.WORK

    /** Whether Eagle must not touch [accountId] at this moment. */
    @Synchronized fun excluded(accountId: String): Boolean = (all()[accountId] ?: unknown).excluded

    /**
     * Asked again at the last step before every request: his choice may have changed since the review or his approval.
     * [approved]: he confirmed this action on its card, so a work account may go on. Throws; nothing was sent.
     */
    fun recheck(accountId: String, approved: Boolean = true) {
        if (excluded(accountId) || !approved && needsApproval(accountId))
            throw ComposioFailure.excluded(ComposioError.PROVIDER)
    }

    /** false = his last choice holds now but could not be written to disk; he has to be told. */
    @Synchronized fun update(accountId: String, change: (Rule) -> Rule): Boolean {
        val current = all()[accountId] ?: return !unsaved
        val edited = change(current)
        val next = edited.copy(alias = edited.alias.filterNot(Char::isISOControl).trim().take(MAX_ALIAS))
        if (next != current) save(AccountRulesText.changed(all(), accountId, next))
        // A choice about what Eagle may touch counts at once, also if the app ends now.
        if (!next.sameLimits(current)) unsaved = !persistence.flush()
        return !unsaved
    }

    private fun save(rules: Map<String, Rule>) {
        cache = rules
        persistence.write(AccountRulesText.encode(rules))
    }
}

/** The rules in this app's private preferences, twice: the second copy is a file of its own. */
internal class AccountRulesStore(private val first: SharedPreferences, private val second: SharedPreferences) :
    AccountRules.Persistence {
    private companion object {
        const val KEY = "rules"
        const val LOST = "lost"
        const val BEFORE = "before"
    }

    override fun read(): String? = first.getString(KEY, null)
    override fun spare(): String? = second.getString(KEY, null)
    override fun write(text: String) = listOf(first, second).forEach { it.edit().putString(KEY, text).apply() }
    /** Both are always tried: one that reached the disk is enough to stay closed after a restart. */
    override fun flush(): Boolean = listOf(first, second).map { it.edit().commit() }.all { it }
    override fun keepDiffering() = listOf(first, second).forEach { copy ->
        copy.getString(KEY, null)?.let { copy.edit().putString(BEFORE, it).apply() }
    }
    override fun keepLost(text: String) = listOf(first, second).forEach { it.edit().putString(LOST, text).apply() }
    override fun lost(): Boolean = first.contains(LOST) || second.contains(LOST)
}
