package org.ecangi.agent.iaaa.spend

import android.content.Context
import android.content.SharedPreferences
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Owner's decision (Dec 11 2026): Eagle's abilities are never trimmed in advance. A meter counts what each paid
 * provider costs, in US dollars, per day and per month. Only the owner sets a monthly budget per provider. Since
 * 31 December 2026 a paid provider without his budget is not used at all, and inside it nothing more is asked. When a
 * budget is reached, paid calls stop and Eagle tells him what was reached; he decides, by raising the budget himself.
 */
object SpendMeter {
    const val DEEPSEEK = "deepseek"
    const val COMPOSIO = "composio"
    const val GEMINI = "gemini"
    /** The owner's own backup model, whichever service it is. */
    const val BACKUP = "backup"

    /** Pure: the meter an exact provider identity is counted under: every version of his own model shares one. */
    fun account(provider: String): String = provider.substringBefore(':')
    private const val PREFS = "eagle_spend"
    private const val MICROS = 1_000_000.0
    private const val CENTS = 100

    /** DeepSeek official prices, USD per 1M tokens: cache hit, cache miss, output. */
    data class Rates(val hit: Double, val miss: Double, val output: Double)

    /** Source: https://api-docs.deepseek.com/quick_start/pricing/ (checked 2026-12-11). */
    const val PRICE_TABLE_VERSION = "deepseek-2026-12-11"
    private val OFF_PEAK = mapOf("flash" to Rates(0.003, 0.15, 0.60), "pro" to Rates(0.022, 0.66, 1.98))
    private val PEAK = mapOf("flash" to Rates(0.006, 0.30, 1.20), "pro" to Rates(0.044, 1.32, 3.96))

    /**
     * Pure: peak = Monday to Friday, 01:00-04:00 and 06:00-10:00 UTC. DeepSeek also treats Chinese public holidays as
     * off-peak; they are not modelled, so on those few days the meter may overstate (never understate) the cost.
     */
    fun isPeak(at: Instant): Boolean {
        val utc = at.atZone(ZoneOffset.UTC)
        if (utc.dayOfWeek == DayOfWeek.SATURDAY || utc.dayOfWeek == DayOfWeek.SUNDAY) return false
        return utc.hour in 1..3 || utc.hour in 6..9
    }

    /** Pure: the price family of a model name; null when this table does not know it (never guessed as free). */
    fun family(model: String): String? = when (model.trim().lowercase()) {
        "deepseek-v4-pro" -> "pro"
        "deepseek-flash", "deepseek-chat", "deepseek-reasoner" -> "flash"
        else -> null
    }

    /** Pure: micro-dollars for one reply; null = unknown model, so the cost is shown as unavailable. */
    fun costMicros(model: String, at: Instant, promptTokens: Long, cachedTokens: Long, outputTokens: Long): Long? {
        val rates = family(model)?.let { (if (isPeak(at)) PEAK else OFF_PEAK)[it] } ?: return null
        val hit = cachedTokens.coerceIn(0, promptTokens)
        val usd = (hit * rates.hit + (promptTokens - hit) * rates.miss + outputTokens * rates.output) / 1_000_000.0
        return Math.round(usd * MICROS)
    }

    /** Pure: an amount reported by a provider ("0.0123" USD) in micro-dollars; null when not USD or not a number. */
    fun reportedMicros(amount: String?, currency: String?): Long? {
        if (currency != "USD") return null
        val micros = amount?.toBigDecimalOrNull()?.movePointRight(6) ?: return null
        if (micros.signum() < 0) return null
        return try { micros.longValueExact() } catch (_: ArithmeticException) { null }
    }

    /** Pure: owner's typed budget. Empty = remove the budget; anything not a number >= 0 = invalid (no change). */
    fun parseBudget(text: String): Pair<Boolean, Double?> {
        val typed = org.ecangi.agent.iaaa.cite.WesternDigits.of(text).trim().removePrefix("$").trim()
        val amount = typed.replace(',', '.').replace('٫', '.').toDoubleOrNull()?.takeIf { it >= 0 && it.isFinite() }
        return (text.isBlank() || amount != null) to amount
    }

    /** Cents; an amount below one cent is shown with four decimals, so a real cost never looks like nothing. */
    fun usd(micros: Long): String = "$" + String.format(java.util.Locale.ROOT,
        when { micros in 1..99 -> "%.6f"; micros in 100 until MICROS.toLong() / CENTS -> "%.4f"; else -> "%.2f" }, micros / MICROS)

    /** A failed durable write must not be presented as a saved budget. */
    class BudgetSaveFailed : java.io.IOException("Budget could not be saved")
    /** Thrown before a paid call once the owner's budget for [provider] is reached; [text] is shown to him. */
    class BudgetReached(val provider: String, text: String) : org.ecangi.agent.iaaa.ProviderFailure.Unavailable(text)

    /** [atMost]: the most this month's replies of unknown cost can have cost; null when some of them has no bound. */
    data class Status(val day: Long, val month: Long, val unknownToday: Boolean, val budget: Long?,
                      val unknownMonth: Boolean = false, val atMost: Long? = null, val budgetSaveFailed: Boolean = false,
                      val accountingInvalid: Boolean = false) {
        val reached: Boolean get() = accountingInvalid || day < 0 || month < 0 || budgetSaveFailed || budget != null && (month >= budget || (atMost ?: 0L) >= budget - month)
        /** No paid call may leave: he set no budget, or it is reached. */
        val closed: Boolean get() = budget == null || reached
        /** A budget cannot be kept over a cost that nobody can bound. */
        val beyondCounting: Boolean get() = budget != null && (unknownMonth || unknownToday) && atMost == null
    }

    class Store internal constructor(private val prefs: SharedPreferences, private val zone: ZoneId) {
        constructor(context: Context, zone: ZoneId = ZoneId.systemDefault()) :
            this(context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE), zone)

        // All store instances in the app process share the same preferences and read-modify-write totals.
        private companion object {
            val LOCK = Any()
            // SharedPreferences may publish its in-process change even when commit fails. Remember only failed
            // transactions, by actual preference-store identity, until a later verified successful save.
            val failedBudgets = java.util.IdentityHashMap<SharedPreferences, MutableMap<String, Long?>>()
            val failedAccounting = java.util.IdentityHashMap<SharedPreferences, MutableSet<String>>()
            fun blocked(provider: String): Nothing =
                throw BudgetReached(provider, "Local usage reservation could not be saved; paid requests are blocked.")
        }

        /** [micros] null: unknown; [atMost] then says what it can have cost at the most, if anybody can say it. */
        fun record(provider: String, at: Instant, micros: Long?, atMost: Long? = null) = synchronized(LOCK) {
            val edit = recordEdit(provider, at.atZone(zone).toLocalDate(), micros, atMost, prefs.edit())
            commit(provider, edit)
            Unit
        }

        private fun recordEdit(provider: String, day: LocalDate, micros: Long?, atMost: Long?,
                               edit: SharedPreferences.Editor): SharedPreferences.Editor {
            require(micros == null || micros >= 0) { "Negative usage is not a charge" }
            require(atMost == null || atMost >= 0) { "Negative cost bound" }
            if (micros == null) {
                val month = month(day)
                val most = if (prefs.getBoolean("$provider:unknown:$month", false)) bound(provider, month) else 0L
                edit.putBoolean("$provider:unknown:$day", true).putBoolean("$provider:unknown:$month", true)
                // Once one reply has no bound the month has none; an earlier version recorded none.
                edit.putLong("$provider:atmost:$month", if (atMost == null || most == null || Long.MAX_VALUE - most < atMost) -1L else most + atMost)
            } else {
                val previousDay = prefs.getLong("$provider:day:$day", 0)
                val previousMonth = prefs.getLong("$provider:month:${month(day)}", 0)
                fun unsafe(sum: Long) = sum < 0 || Long.MAX_VALUE - sum < micros
                fun add(sum: Long) = if (unsafe(sum)) Long.MAX_VALUE else sum + micros
                edit.putLong("$provider:day:$day", add(previousDay))
                edit.putLong("$provider:month:${month(day)}", add(previousMonth))
                if (unsafe(previousDay) || unsafe(previousMonth)) {
                    edit.putBoolean("$provider:unknown:$day", true).putBoolean("$provider:unknown:${month(day)}", true)
                        .putLong("$provider:atmost:${month(day)}", -1)
                }
            }
            return edit
        }

        private fun commit(provider: String, edit: SharedPreferences.Editor): Boolean {
            // A result cannot be called accounted for before its storage write is durable. If storage fails,
            // keep this process fail-closed; later successful records must not erase the already unknown amount.
            val saved = runCatching { edit.commit() }.getOrDefault(false)
            if (!saved) failedAccounting.getOrPut(prefs) { mutableSetOf() }.add(provider)
            return saved
        }

        /** The ticket and its totals are one durable preference transaction, before any transport. */
        internal data class Reservation(val provider: String, val day: LocalDate, val key: String, val bound: Long?)

        private data class Pending(val count: Long, val capped: Long, val unbounded: Long, val dayCount: Long) {
            val valid get() = count >= 0 && capped >= 0 && unbounded in 0..count &&
                dayCount in 0..count && (count != 0L || capped == 0L)
        }

        // Extract only the preference-key codec; the Store continues to own the same shared lock and commits.
        private class PendingLedger(private val prefs: SharedPreferences) {
            private fun month(day: LocalDate) = day.toString().take(7)
            private fun key(provider: String, period: String, kind: String) = "$provider:pending:$period:$kind"

            fun read(provider: String, day: LocalDate) = Pending(
                prefs.getLong(key(provider, month(day), "count"), 0),
                prefs.getLong(key(provider, month(day), "bound"), 0),
                prefs.getLong(key(provider, month(day), "unbounded"), 0),
                prefs.getLong(key(provider, day.toString(), "count"), 0))

            fun edit(provider: String, day: LocalDate, value: Pending, edit: SharedPreferences.Editor) =
                edit.putLong(key(provider, month(day), "count"), value.count)
                    .putLong(key(provider, month(day), "bound"), value.capped)
                    .putLong(key(provider, month(day), "unbounded"), value.unbounded)
                    .putLong(key(provider, day.toString(), "count"), value.dayCount)
        }
        private val reservations = PendingLedger(prefs)

        internal fun reserve(provider: String, at: Instant, atMost: Long?, validate: (Status) -> Unit): Reservation =
            synchronized(LOCK) {
                require(atMost == null || atMost >= 0)
                val day = at.atZone(zone).toLocalDate()
                val before = status(provider, day)
                if (before.accountingInvalid || before.budgetSaveFailed) blocked(provider)
                validate(before)
                val old = reservations.read(provider, day)
                val next = try {
                    Pending(Math.addExact(old.count, 1), Math.addExact(old.capped, atMost ?: 0),
                        Math.addExact(old.unbounded, if (atMost == null) 1 else 0), Math.addExact(old.dayCount, 1))
                } catch (_: ArithmeticException) { blocked(provider) }
                val ticket = Reservation(provider, day, "$provider:reservation:${java.util.UUID.randomUUID()}", atMost)
                val edit = reservations.edit(provider, day, next, prefs.edit()).putLong(ticket.key, atMost ?: -1L)
                if (!commit(provider, edit)) blocked(provider)
                ticket
            }

        /** Replace the reservation with its receipt or durable uncertainty in the SAME transaction. A definitely
         * unsent/rejected attempt releases it without charging. An absent ticket is never charged twice. */
        internal fun finish(ticket: Reservation, micros: Long?, unknown: Boolean): Boolean = synchronized(LOCK) {
            val value = prefs.getLong(ticket.key, -2L)
            if (value == -2L) return@synchronized false
            val old = reservations.read(ticket.provider, ticket.day)
            val next = Pending(old.count - 1, old.capped - (ticket.bound ?: 0),
                old.unbounded - if (ticket.bound == null) 1 else 0, old.dayCount - 1)
            if (!old.valid || !next.valid || value != (ticket.bound ?: -1L)) {
                failedAccounting.getOrPut(prefs) { mutableSetOf() }.add(ticket.provider)
                return@synchronized false
            }
            var edit = reservations.edit(ticket.provider, ticket.day, next, prefs.edit()).remove(ticket.key)
            if (unknown || micros != null)
                edit = recordEdit(ticket.provider, ticket.day, micros, ticket.bound, edit)
            commit(ticket.provider, edit)
        }

        fun status(provider: String, today: LocalDate = LocalDate.now(zone)) = synchronized(LOCK) {
            val failed = failedBudgets[prefs]
            val blocked = failed?.containsKey(provider) == true
            val budget = if (blocked) failed?.get(provider) else prefs.getLong("$provider:budget", -1).takeIf { it >= 0 }
            val day = prefs.getLong("$provider:day:$today", 0)
            val monthTotal = prefs.getLong("$provider:month:${month(today)}", 0)
            val pending = reservations.read(provider, today)
            val corrupt = day < 0 || monthTotal < 0 || !pending.valid || failedAccounting[prefs]?.contains(provider) == true
            val recordedUnknown = prefs.getBoolean("$provider:unknown:${month(today)}", false)
            val priorBound = bound(provider, month(today))
            val upper = when {
                corrupt || pending.unbounded > 0 -> null
                recordedUnknown && priorBound == null -> null
                pending.count == 0L -> priorBound
                else -> runCatching { Math.addExact(priorBound ?: 0, pending.capped) }.getOrNull()
            }
            Status(day.coerceAtLeast(0), monthTotal.coerceAtLeast(0),
                corrupt || pending.dayCount > 0 || prefs.getBoolean("$provider:unknown:$today", false), budget,
                corrupt || pending.count > 0 || recordedUnknown, upper, blocked, corrupt)
        }

        fun statusAt(provider: String, at: Instant): Status = status(provider, at.atZone(zone).toLocalDate())

        private fun bound(provider: String, month: String): Long? =
            prefs.getLong("$provider:atmost:$month", -1L).takeIf { it >= 0 }

        /** Only the owner calls this (settings); null removes the budget. Saved at once so a restart keeps it. */
        fun setBudget(provider: String, usd: Double?) = synchronized(LOCK) {
            require(usd == null || usd.isFinite() && usd >= 0) { "Invalid monthly budget" }
            val before = status(provider).budget
            val wanted = if (usd == null) null else Math.round(usd * MICROS)
            val saved = runCatching {
                val edit = prefs.edit()
                if (wanted == null) edit.remove("$provider:budget") else edit.putLong("$provider:budget", wanted)
                edit.commit() && prefs.getLong("$provider:budget", -1).takeIf { it >= 0 } == wanted
            }.getOrDefault(false)
            if (!saved) {
                failedBudgets.getOrPut(prefs) { mutableMapOf() }[provider] = before
                throw BudgetSaveFailed()
            }
            failedBudgets[prefs]?.let { pending -> pending.remove(provider); if (pending.isEmpty()) failedBudgets.remove(prefs) }
            Unit
        }

        private fun month(day: LocalDate) = day.toString().take(7)
    }
}
