package org.ecangi.agent.iaaa.perf

import org.ecangi.agent.iaaa.diag.Incident
import java.time.LocalDate

/**
 * What is too slow, and what became slower than it was. The limits are Android's own (start 5 s, freeze 0.7 s, no
 * answer 5 s, awake in the background 2 h a day). Few measurements prove nothing, so each rule says how many it needs.
 */
internal object PaceRules {
    private const val MEGABYTE = 1024L * 1024
    const val COLD_LIMIT_MS = 5_000L
    const val NO_ANSWER_MS = 5_000L
    const val AWAKE_LIMIT_MS = 2 * 3_600_000L
    const val NETWORK_LIMIT = 200L * MEGABYTE
    const val LATE_TOUCH_MS = 100L
    const val SLOW_FRAME_MS = 50L
    val IDS = setOf("slow-start", "ui-freeze", "late-touch", "background-use", "low-memory", "slower-than-before")

    private const val RECENT_DAYS = 3L
    private const val STARTS = 3
    private const val FREEZES = 5
    private const val SHORTAGES = 3
    private const val TOUCHES = 50L
    private const val PERCENT = 100
    private const val LATE_PERCENT = 10

    /** One thing that can be compared: its value over some days (null = too few measurements), and what is noise. */
    private class Measure(val name: String, val unit: String, val noise: Double, val of: (List<PaceDay>) -> Double?)

    private const val TREND_STARTS = 5
    private const val TREND_FRAMES = 500L
    private const val TREND_DAYS = 3
    private const val WORSE = 1.5

    private val measures = listOf(
        Measure("start", "ms", noise = 300.0) { all ->
            all.flatMap { it.cold }.takeIf { it.size >= TREND_STARTS }?.let { median(it).toDouble() } },
        Measure("frozen or slow frames", "%", noise = 3.0) { all ->
            share(all.sumOf { it.slow + it.frozen }, all.sumOf { it.frames }, TREND_FRAMES) },
        Measure("late touches", "%", noise = 3.0) { all -> share(all.sumOf { it.late }, all.sumOf { it.touches }, TOUCHES) },
        Measure("processor time a day", "ms", noise = 60_000.0) { all ->
            all.filter { it.use.cpuMs > 0 }.takeIf { it.size >= TREND_DAYS }?.map { it.use.cpuMs }?.average() }
    )

    fun median(all: List<Long>): Long = all.sorted()[all.size / 2]

    private fun share(part: Long, whole: Long, least: Long): Double? =
        if (whole < least) null else part * PERCENT.toDouble() / whole

    /** [measured] = the rules that had enough to judge by; a rule without measurements proves neither good nor bad. */
    data class Result(val measured: Set<String>, val incidents: List<Incident>)

    fun incidents(days: Map<LocalDate, PaceDay>, today: LocalDate): List<Incident> =
        judge(days.map { PaceLog.Sample(it.key, "", it.value) }, today, "").incidents

    /**
     * The limits look at the last [RECENT_DAYS] days of this [build] alone, so a slow older version is not held against
     * the one that corrected it. The comparison is with everything before that, whatever the version.
     */
    fun judge(samples: List<PaceLog.Sample>, today: LocalDate, build: String): Result {
        val (now, before) = samples.filter { !it.day.isAfter(today) }
            .partition { it.build == build && it.day.isAfter(today.minusDays(RECENT_DAYS)) }
        val recent = now.associate { it.day to it.pace }
        val then = before.map { it.pace }
        return Result(measured(recent.values.toList(), then), over(recent) + trend(recent.values.toList(), then))
    }

    private fun measured(recent: List<PaceDay>, before: List<PaceDay>): Set<String> = buildSet {
        if (recent.sumOf { it.cold.size } >= STARTS) add("slow-start")
        if (recent.sumOf { it.frames } >= TREND_FRAMES) { add("ui-freeze"); add("low-memory") }
        if (recent.sumOf { it.touches } >= TOUCHES) add("late-touch")
        if (recent.any { it.use != PhoneUse() }) add("background-use")
        if (measures.all { it.of(recent) != null && it.of(before) != null }) add("slower-than-before")
    }

    private fun over(recent: Map<LocalDate, PaceDay>): List<Incident> = buildList {
        val starts = recent.values.flatMap { it.cold }
        if (starts.size >= STARTS && median(starts) > COLD_LIMIT_MS) add(incident("slow-start", Incident.Severity.P2,
            "Eagle opens slowly", Proof("ready within $COLD_LIMIT_MS ms", "half of the starts take ${median(starts)} ms or more",
            listOf("starts=${starts.size}", "slowest=${starts.max()} ms"))))
        val worst = recent.values.mapNotNull { it.worst }.maxByOrNull { it.ms }
        val freezes = recent.values.sumOf { it.freezes }
        if (worst != null && (worst.ms >= NO_ANSWER_MS || freezes >= FREEZES)) add(incident("ui-freeze",
            if (worst.ms >= NO_ANSWER_MS) Incident.Severity.P2 else Incident.Severity.P3, "The screen stopped answering",
            Proof("no stop of ${FreezeWatch.FREEZE_MS} ms or more", "$freezes stops, the longest ${worst.ms} ms",
                worst.where.map { "at $it" }, if (worst.where.isEmpty()) Incident.Cause.UNKNOWN else Incident.Cause.PROBABLE)))
        val touches = recent.values.sumOf { it.touches }
        val late = share(recent.values.sumOf { it.late }, touches, TOUCHES)
        if (late != null && late > LATE_PERCENT) add(incident("late-touch", Incident.Severity.P3, "Touches are answered late",
            Proof("taken within $LATE_TOUCH_MS ms", "${late.toInt()}% later than that",
                listOf("touches=$touches", "worst=${recent.values.maxOf { it.worstTouch }} ms"))))
        val heavy = recent.entries.firstOrNull { (_, d) ->
            d.use.awakeMs > AWAKE_LIMIT_MS || d.use.received + d.use.sent > NETWORK_LIMIT }
        if (heavy != null) heavy.value.use.let { u -> add(incident("background-use", Incident.Severity.P3,
            "Eagle used a lot of battery or network in one day",
            Proof("awake under 2 h and under ${mb(NETWORK_LIMIT)} MB a day",
                "awake ${u.awakeMs / MINUTE_MS} min, ${mb(u.received + u.sent)} MB",
                listOf("day=${heavy.key}", "jobs=${u.jobs}", "processor=${u.cpuMs} ms")))) }
        val short = recent.values.sumOf { it.lowMemory }
        if (short >= SHORTAGES) add(incident("low-memory", Incident.Severity.P3, "The phone ran short of memory while Eagle was open",
            Proof("rarely", "$short times in $RECENT_DAYS days", emptyList(), Incident.Cause.PROBABLE)))
    }

    /** The recent days against the ones before them; both sides need enough measurements. */
    private fun trend(now: List<PaceDay>, before: List<PaceDay>): List<Incident> =
        measures.mapNotNull { m ->
            val then = m.of(before) ?: return@mapNotNull null
            val new = m.of(now) ?: return@mapNotNull null
            if (new < then * WORSE || new - then < m.noise) return@mapNotNull null
            incident("slower-than-before", Incident.Severity.P3, "Eagle became slower: ${m.name}",
                Proof("about ${then.toLong()} ${m.unit}, as in the ${before.size} days before",
                    "${new.toLong()} ${m.unit} in the last $RECENT_DAYS days", listOf("measure=${m.name}"),
                    Incident.Cause.PROBABLE), m.name)
        }

    /** What should have been, what was measured instead, and what shows it. */
    private class Proof(val expected: String, val observed: String, val evidence: List<String>,
                        val cause: Incident.Cause = Incident.Cause.CONFIRMED)

    private fun incident(rule: String, severity: Incident.Severity, title: String, proof: Proof, key: String = "") =
        Incident(Incident.fingerprint(COMPONENT, rule, code = key), COMPONENT, rule, severity, title, proof.expected,
            proof.observed, proof.evidence, proof.cause)

    private fun mb(bytes: Long) = bytes / MEGABYTE
    private const val MINUTE_MS = 60_000L
    const val COMPONENT = "performance"
}
