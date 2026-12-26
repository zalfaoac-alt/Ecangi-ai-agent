package org.ecangi.agent.iaaa.promises

import android.content.Context
import kotlinx.coroutines.CancellationException
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.composio.ComposioModule
import org.ecangi.agent.iaaa.deepmemory.EvidenceOrder
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Separates slow secure preparation from the local, owner-authorized publication of a Gmail scan. */
internal object PromisePublication {
    /** Optional instance-scoped test seam; the app uses the active registry and native connector. */
    class Entry(
        val registry: ModuleRegistry,
        val scan: suspend (Context, SessionToolApproval, Lease, PromiseScan.Continuation?) -> PromiseScan.ScanResult
    )

    fun interface Permit {
        fun publish(checkpoint: () -> Unit, replace: () -> Unit)
    }

    /** The owner's own tap or order about one commitment: his decision is saved even while the service is stopped. */
    val ownerDecision = Permit { checkpoint, replace -> checkpoint(); replace() }

    val foregroundOnly = Permit { checkpoint, replace ->
        synchronized(ScreenPolicy) {
            requireNotStopped()
            checkpoint()
            replace()
        }
    }

    class Lease internal constructor(
        private val registry: ModuleRegistry,
        val generation: ModuleRegistry.OperationGeneration,
        private val moduleId: String,
        private val isCurrentRegistry: () -> Boolean
    ) : Permit {
        fun active(): Boolean = !ScreenPolicy.stopped.get() && isCurrentRegistry() &&
            registry.operationGeneration(moduleId) == generation

        override fun publish(checkpoint: () -> Unit, replace: () -> Unit) {
            // Registry transitions (including the screen module) already take locks in this order.
            synchronized(registry) {
                requireNotStopped()
                if (!active()) throw PromiseScan.Unavailable()
                synchronized(ScreenPolicy) {
                    requireNotStopped()
                    // Recheck Stop (including Stop + Resume) without doing credential I/O under this lock.
                    if (!isCurrentRegistry() || !registry.sameStopGeneration(generation)) {
                        throw PromiseScan.Unavailable()
                    }
                    checkpoint()
                    replace()
                }
            }
        }
    }

    fun admit(
        registry: ModuleRegistry, moduleId: String = ComposioModule.ID, isCurrentRegistry: () -> Boolean
    ): Lease? = registry.operationGeneration(moduleId)?.let { Lease(registry, it, moduleId, isCurrentRegistry) }
            ?.takeIf(Lease::active)

    /** A scan must not quarantine corrupt canonical data before its publication boundary. */
    fun read(primary: File, validate: (String) -> Unit): String? {
        check(!SecureJson.isRouted(primary)) { "Promises publication needs a local file" }
        val previous = File(primary.path + ".prev")
        if (!primary.exists() && !previous.exists()) return null
        return readableCopy(primary, validate) ?: readableCopy(previous, validate)
            ?: throw SecureJson.Damaged("Promises storage could not be read")
    }

    /** Both staged files use the existing sealing and fsync; only namespace changes run under the permit. */
    fun store(
        primary: File, body: String, validate: (String) -> Unit,
        permit: Permit, checkpoint: () -> Unit
    ) {
        check(!SecureJson.isRouted(primary)) { "Promises publication needs a local file" }
        validate(body)   // What could not be read back is never written.
        val oldBody = if (primary.exists()) readableCopy(primary, validate) else null
        val damagedPrimary = primary.exists() && oldBody == null
        val previousFile = File(primary.path + ".prev")
        if (damagedPrimary && readableCopy(previousFile, validate) == null) {
            throw SecureJson.Damaged("No readable copy of promises; nothing was written")
        }
        val parent = checkNotNull(primary.parentFile)
        parent.mkdirs()
        val stage = Files.createTempDirectory(parent.toPath(), ".promises-stage-").toFile()
        val next = File(stage, "next")
        val previous = File(stage, "previous")
        try {
            if (oldBody != null) SecureJson.write(previous, oldBody)
            SecureJson.write(next, body)
            permit.publish(checkpoint) {
                if (damagedPrimary) SecureJson.moveAside(primary, ".damaged-" + System.currentTimeMillis())
                if (oldBody != null) replace(previous, previousFile)
                EvidenceOrder.changing(PromiseStore.revision) { replace(next, primary) }
                org.ecangi.agent.iaaa.notice.NoticeCare.changed()
            }
        } finally {
            stage.deleteRecursively()
        }
    }

    private fun readableCopy(file: File, validate: (String) -> Unit): String? = try {
        SecureJson.decode(file.readBytes()).also(validate)
    } catch (_: Exception) {
        null
    }

    private fun requireNotStopped() {
        if (ScreenPolicy.stopped.get()) throw CancellationException("Stopped")
    }

    private fun replace(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), REPLACE_EXISTING, ATOMIC_MOVE)
    }
}
