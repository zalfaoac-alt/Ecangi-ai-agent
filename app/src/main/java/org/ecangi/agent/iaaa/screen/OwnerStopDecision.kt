package org.ecangi.agent.iaaa.screen

import java.io.File
import java.io.FileOutputStream

/** Device-local stop guard. A failed preference commit must not resurrect an earlier running state. */
internal class OwnerStopDecision(
    private val marker: File,
    private val readPreference: () -> Boolean,
    private val writePreference: (Boolean) -> Boolean
) {
    fun stopped(): Boolean = runCatching { marker.exists() || readPreference() }.getOrDefault(true)

    fun stop(): Boolean {
        // Separate file from preferences; keep it until an explicit, durably saved Resume.
        val guarded = runCatching {
            FileOutputStream(marker).use { it.write(1); it.fd.sync() }
            true
        }.getOrDefault(false)
        val saved = runCatching { writePreference(true) }.getOrDefault(false)
        return guarded || saved
    }

    fun resume(): Boolean {
        if (!runCatching { writePreference(false) }.getOrDefault(false)) return false
        return runCatching { !marker.exists() || marker.delete() }.getOrDefault(false)
    }
}
