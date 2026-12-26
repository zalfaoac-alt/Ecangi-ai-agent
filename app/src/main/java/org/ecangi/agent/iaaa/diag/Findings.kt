package org.ecangi.agent.iaaa.diag

import android.content.Context
import org.ecangi.agent.iaaa.perf.PaceDay
import org.ecangi.agent.iaaa.perf.PaceRules
import org.ecangi.agent.iaaa.perf.PaceWatch
import org.ecangi.agent.iaaa.perf.PhoneRoom
import java.time.LocalDate

/**
 * What the self-check learns by measuring: the services at every start; the speed, the databases and the free space
 * once a day. [ran] = rules that had enough to judge by, [proven] = incidents a new measurement showed to be over.
 */
internal data class Findings(val incidents: List<Incident>, val ran: Set<String> = emptySet(),
                             val proven: Set<String> = emptySet(), val lines: List<String> = emptyList()) {
    operator fun plus(o: Findings) = Findings(incidents + o.incidents, ran + o.ran, proven + o.proven, lines + o.lines)

    companion object {
        const val ROOM_RULE = "storage-low"

        fun of(c: Context, daily: Boolean): Findings {
            val parts = listOf<() -> Findings>({ services(ServiceWatch.log(c).all()) }) + if (!daily) emptyList() else listOf(
                { speed(c) }, { databases(DatabaseCheck.run(DatabaseCheck.sources(c))) }, { room(PhoneRoom.free(c.filesDir)) },
                { Findings(Resources.largeStores(Resources.storeFiles(c)), setOf("store-size")) })
            return parts.map(::part).reduce(Findings::plus)
        }

        /** One check that fails is reported itself and does not stop the others. */
        fun part(look: () -> Findings): Findings = runCatching(look).getOrElse { e ->
            Findings(listOf(Incident(Incident.fingerprint("diagnostics", "check-failed", e.javaClass.name), "diagnostics", "check-failed",
                Incident.Severity.P3, "A part of the self-check could not run", "every check runs", e.javaClass.simpleName,
                Sanitize.frames(e).map { "at $it" }))) }

        fun services(all: List<ServiceState>) = Findings(ServiceRules.incidents(all), proven = ServiceRules.proven(all))

        fun databases(results: List<DatabaseCheck.Result>) = Findings(DatabaseCheck.incidents(results),
            proven = DatabaseCheck.proven(results), lines = results.map(DatabaseCheck::line))

        fun room(free: Long): Findings {
            val incident = Incident(Incident.fingerprint("storage", ROOM_RULE), "storage", ROOM_RULE, Incident.Severity.P2,
                "The phone is almost full", "at least ${PhoneRoom.LOW / MB} MB free", "${free / MB} MB free",
                cause = Incident.Cause.CONFIRMED)
            return if (free < PhoneRoom.LOW) Findings(listOf(incident)) else Findings(emptyList(), proven = setOf(incident.fingerprint))
        }

        private fun speed(c: Context): Findings {
            PaceWatch.save(c)
            val samples = PaceWatch.log(c).samples()
            val today = LocalDate.now()
            val judged = PaceRules.judge(samples, today, Diagnostics.build)
            val week = samples.filter { it.day.isAfter(today.minusDays(WEEK)) && !it.day.isAfter(today) }.map { it.pace }
            return Findings(judged.incidents, judged.measured, lines = lines(week.fold(PaceDay()) { all, one -> all + one }))
        }

        /** Seven days in a few lines; what was not measured says so. */
        fun lines(d: PaceDay): List<String> {
            fun share(part: Long, whole: Long) = if (whole == 0L) "not measured" else "${part * PERCENT / whole}% of $whole"
            return listOf(
                "opening, last 7 days: " + if (d.cold.isEmpty()) "not measured" else "half within ${PaceRules.median(d.cold)} ms (${d.cold.size} starts)",
                "slow or frozen frames, last 7 days: " + share(d.slow + d.frozen, d.frames),
                "late touches, last 7 days: " + share(d.late, d.touches),
                "screen stops of 0.7 s or more, last 7 days: ${d.freezes}" + (d.worst?.let { ", the longest ${it.ms} ms" } ?: ""),
                "used by Eagle, last 7 days (counted by Android): " + d.use.let { u ->
                    "processor ${u.cpuMs / SECOND} s, awake in the background ${u.awakeMs / SECOND} s, ${u.jobs} background jobs, " +
                        "received ${u.received / KB} KB, sent ${u.sent / KB} KB" })
        }

        private const val WEEK = 7L
        private const val PERCENT = 100
        private const val SECOND = 1_000L
        private const val KB = 1024L
        private const val MB = 1024L * 1024
    }
}
