package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.CancellationException
import java.util.concurrent.ConcurrentHashMap

/**
 * One permission of the owner as it stood when it was asked for; without a [source], the engine itself. Once he takes
 * it back or changes it, it is over for the work that began under it, also when he gives it again a moment later.
 */
internal class CommitmentGrant(private val source: CommitmentSource?, private val version: Long) {
    val holds: Boolean get() = CommitmentConsent.version(source) == version
}

/** Counts his changes of what the engine may read. Work never outlives the app's process, so nothing is stored. */
internal object CommitmentConsent {
    private const val ENGINE = "engine"
    private val versions = ConcurrentHashMap<String, Long>()

    fun version(source: CommitmentSource?): Long = versions[source?.name ?: ENGINE] ?: 0

    fun changed(before: CommitmentSettings, after: CommitmentSettings) {
        if (before.on != after.on) next(ENGINE)
        val folders = before.allowedFolders != after.allowedFolders || before.blockedFolders != after.blockedFolders
        CommitmentSource.entries.forEach { source ->
            val other = before.allows(source) != after.allows(source)
            if (other || folders && source == CommitmentSource.FILES) next(source.name)
        }
    }

    private fun next(key: String) { versions.merge(key, 1) { old, one -> old + one } }
}

/** What a round may still do: the engine runs, and he still allows the source that is being read. */
internal class CommitmentGate(states: CommitmentStateStore, private val active: () -> Boolean) {
    /** He took back or changed the permission of the source being read: nothing more of it is read, asked or kept. */
    class Withdrawn : Exception("Permission withdrawn")

    private val running = states.grant(null)
    var reading: CommitmentGrant? = null

    /** The permissions this step works under, as he left them; asked without a lock or storage. */
    fun granted(): Boolean = running?.holds == true && reading?.holds != false

    fun requireActive() {
        if (!active()) stopped()
        requireRunning()
    }

    private fun requireRunning() { if (running?.holds != true) stopped() }

    private fun stopped(): Nothing = throw CancellationException("Commitment engine stopped")

    fun requireGranted() {
        requireRunning()
        if (reading?.holds == false) throw Withdrawn()
    }

    fun requireMay() {
        requireActive()
        requireGranted()
    }
}
