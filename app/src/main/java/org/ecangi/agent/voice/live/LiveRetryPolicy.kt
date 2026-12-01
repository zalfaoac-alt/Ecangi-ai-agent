package org.ecangi.agent.voice.live

/** Retry the transport, never replay a previous action. Stop/revoked permission always wins. */
internal object LiveRetryPolicy {
    fun failures(previous: Int, connectedMs: Long): Int = if (connectedMs >= 30000) 1 else previous + 1
    fun delayMs(failures: Int, allowed: Boolean): Long? =
        if (!allowed) null else when (failures) { 1 -> 750L; 2 -> 2000L; 3 -> 5000L; else -> null }
}
