package org.ecangi.agent

import android.app.Application
import org.ecangi.agent.iaaa.deepmemory.StagedMemoryRestore

class IgnacioApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // The participating stores refuse to open incomplete generations while recovery runs.
        Thread({
            // Keystore can be temporarily unavailable after startup; do not erase pending recovery.
            for (delay in longArrayOf(0L, 500L, 2_000L, 8_000L)) {
                try {
                    if (delay > 0) Thread.sleep(delay)
                    StagedMemoryRestore.recoverPending(this)
                    break
                } catch (_: InterruptedException) { break }
                catch (_: Exception) { /* Keep the journal and keep affected stores unavailable. */ }
            }
        }, "eagle-memory-restore-recovery").start()
    }
}
