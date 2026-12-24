package org.ecangi.agent.iaaa.deepmemory

/** What still stands between the owner and a memory he can always get back. */
internal enum class Missing {
    SECOND_CREDENTIAL, CREDENTIAL_CHECK, SECOND_COPY, COPY_AWAY_FROM_PHONE, FRESH_COPY, BACKUP_WORKS
}

/** Pure rules: protection is called active only when every part was enrolled and really checked. */
internal object RecoveryReadiness {
    private const val DAY_MS = 86_400_000L
    /** Automatic copies follow every answer and every twelve hours; a week without one is a fault. */
    const val AUTOMATIC_FRESH_MS = 7 * DAY_MS
    /** The offline file is renewed by hand. */
    const val OFFLINE_FRESH_MS = 90 * DAY_MS
    private const val ALERT_AFTER_MS = 2 * DAY_MS
    private const val ALERT_EVERY_MS = 3 * DAY_MS
    /** A copy may end just after the moment it is compared with. */
    private const val CLOCK_ROOM_MS = 60_000L
    private const val CREDENTIALS = 2
    private const val COPIES = 2

    fun fresh(t: BackupTarget, s: TargetStatus, now: Long): Boolean = s.okAt > 0 &&
        !passed(s.okAt, now, if (t == BackupTarget.OFFLINE) OFFLINE_FRESH_MS else AUTOMATIC_FRESH_MS)

    /**
     * Whether more than [span] went by since [at]. A time still to come was written while the phone's clock was ahead:
     * it proves nothing, so it never silences a warning and never makes a copy look recent.
     */
    fun passed(at: Long, now: Long, span: Long): Boolean = now - at > span || at - now > CLOCK_ROOM_MS

    /** How many copies would have to be lost separately. */
    private fun separate(copies: Collection<TargetStatus>): Int = copies.fold(emptyList<TargetStatus>()) { kept, c ->
        if (kept.any { BackupDistance.together(it.places, c.places) }) kept else kept + c
    }.size

    fun missing(enrolled: Set<Credential>, verified: Set<Credential>, targets: Map<BackupTarget, TargetStatus>,
                problem: BackupProblem?, now: Long, waiting: Set<Credential> = emptySet()): Set<Missing> {
        // Eagle's own storage goes with the app, so it never counts as one of the two copies.
        val outside = targets.filter { (t, s) -> t != BackupTarget.PHONE && s.chosen && s.okAt > 0 }
        val good = outside.filter { (t, s) -> fresh(t, s, now) }
        return buildSet {
            if (enrolled.size < CREDENTIALS) add(Missing.SECOND_CREDENTIAL)
            val toCheck = minOf(CREDENTIALS, maxOf(enrolled.size, 1))
            if ((enrolled intersect verified).size < toCheck || waiting.isNotEmpty()) add(Missing.CREDENTIAL_CHECK)
            val copies = separate(outside.values)
            if (copies < COPIES) add(Missing.SECOND_COPY)
            if (outside.values.none { it.awayFromPhone }) add(Missing.COPY_AWAY_FROM_PHONE)
            val staleAway = outside.values.any { it.awayFromPhone } && good.values.none { it.awayFromPhone }
            if (copies >= COPIES && (separate(good.values) < COPIES || staleAway)) add(Missing.FRESH_COPY)
            if (problem != null || targets.values.any { it.chosen && it.failingSince > 0 }) add(Missing.BACKUP_WORKS)
        }
    }

    /** Tell him outside the app when copies have been failing for two days; then at most every three days. */
    fun shouldAlert(failingSince: List<Long>, alertedAt: Long, now: Long): Boolean =
        failingSince.any { it > 0 && passed(it, now, ALERT_AFTER_MS - 1) } && passed(alertedAt, now, ALERT_EVERY_MS - 1)
}
