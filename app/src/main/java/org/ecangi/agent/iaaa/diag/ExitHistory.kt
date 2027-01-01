package org.ecangi.agent.iaaa.diag

import org.ecangi.agent.iaaa.diag.Incident.Severity

/**
 * Phase 5A (Android-native, ApplicationExitInfo, API 30+): why the app's process ended last time, read after restart.
 * Only reasons that point to a fault become incidents; a normal stop by him or by Android is not a fault.
 */
object ExitHistory {
    data class Exit(val reason: Int, val status: Int, val time: Long, val description: String, val pss: Long)
    data class Meaning(val severity: Severity, val label: String, val fault: Boolean)

    /** Reason codes of android.app.ApplicationExitInfo (stable platform constants). */
    fun meaning(reason: Int): Meaning = when (reason) {
        4 -> Meaning(Severity.P1, "crash (Java/Kotlin)", true)
        5 -> Meaning(Severity.P1, "native crash", true)
        6 -> Meaning(Severity.P1, "not responding (ANR)", true)
        7 -> Meaning(Severity.P1, "failed to start", true)
        9 -> Meaning(Severity.P2, "stopped by Android for using too many resources", true)
        3 -> Meaning(Severity.P3, "stopped by Android for low memory", true)
        2 -> Meaning(Severity.P3, "killed by a signal", true)
        12 -> Meaning(Severity.P3, "a process it depends on died", true)
        14 -> Meaning(Severity.P4, "frozen by Android", false)
        8 -> Meaning(Severity.P4, "a permission was changed", false)
        10, 11 -> Meaning(Severity.P4, "stopped by the owner", false)
        1 -> Meaning(Severity.P4, "the app ended itself", false)
        15, 16 -> Meaning(Severity.P4, "app updated or package changed", false)
        else -> Meaning(Severity.P4, "other or unknown ($reason)", false)
    }

    /** Exits newer than the last one already looked at, oldest first, faults only. */
    fun newFaults(exits: List<Exit>, seenUntil: Long): List<Pair<Exit, Meaning>> =
        exits.filter { it.time > seenUntil }.sortedBy { it.time }.map { it to meaning(it.reason) }.filter { it.second.fault }

    fun incident(e: Exit, m: Meaning) = Incident(
        Incident.fingerprint("process", "exit-${e.reason}", code = e.status.toString()), "process", "exit-${e.reason}", m.severity,
        "The app's process ended: ${m.label}", "The app keeps running until he closes it",
        "Android recorded: ${m.label} (status ${e.status})",
        listOf("time=${Stamp.full(e.time)}", "memoryPssKb=${e.pss}", "detail=${Sanitize.text(e.description, 200)}"),
        if (m.fault) Incident.Cause.PROBABLE else Incident.Cause.UNKNOWN)
}
