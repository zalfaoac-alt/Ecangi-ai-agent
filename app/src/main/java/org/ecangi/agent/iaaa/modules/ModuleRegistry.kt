package org.ecangi.agent.iaaa.modules

import android.content.Context
import android.content.pm.PackageManager
import androidx.work.WorkManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolPermission
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/** Isolated modules: every new id starts disabled, and only enabled tools are exported. */
class ModuleRegistry(
    private val stateFile: File,
    val audit: ModuleAuditLog,
    private val cancelTag: (String) -> Unit = {},
    private val permissionGranted: (String) -> Boolean = { true }
) {
    data class Row(val id: String, val name: String, val description: String,
                   val risk: ModuleRisk, val permissions: List<String>, val enabled: Boolean)
    data class BoundTool(val moduleId: String, val tool: NativeTool, val permission: ToolPermission)
    private val modules = linkedMapOf<String, AgentModule>()
    /** Modules the owner switched on or off himself: a default never overrides his choice. */
    private val chosen = mutableSetOf<String>()
    /** True when a state file existed but could not be read: an owner decision may be lost, so nothing defaults on. */
    private val lostMark = File(stateFile.parentFile, stateFile.name + ".lost")
    @Volatile private var stateLost = lostMark.exists()
    private val saved = readState().also { if (lostMark.exists()) it.clear() }   // an unsaved decision: all off
    /** Counts every disable, stop and enable of a module: an approval card or a running operation belongs to one. */
    private val generations = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** True while the last attempt to write the module state to disk failed (the in-memory state is still enforced). */
    @Volatile var durable: Boolean = true
        private set
    private val stopGeneration = java.util.concurrent.atomic.AtomicLong()
    internal data class OperationGeneration(val module: Long, val stop: Long)

    @Synchronized internal fun operationGeneration(id: String): OperationGeneration? =
        generationIfEnabled(id)?.let { OperationGeneration(it, stopGeneration.get()) }

    internal fun sameStopGeneration(generation: OperationGeneration): Boolean = stopGeneration.get() == generation.stop

    /** Without the registry's lock, for a write that Stop or the switch may be waiting for: every disable moves on. */
    internal fun stillCurrent(id: String, operation: OperationGeneration): Boolean =
        sameStopGeneration(operation) && (generations[id] ?: 0L) == operation.module

    internal fun invalidateForStop() { stopGeneration.incrementAndGet() }

    private val state = MutableStateFlow<List<Row>>(emptyList())
    val rows: StateFlow<List<Row>> = state

    @Synchronized fun register(module: AgentModule) {
        require(module.id.matches(Regex("[a-zA-Z0-9_.-]{1,64}")))
        require(module.id !in modules) { "Duplicate module id" }
        val names = module.tools.map { it.definition.name }
        require(names.size == names.toSet().size)
        require(names.toSet() == module.toolPermissions.keys)
        require(names.all { it.matches(Regex("[a-zA-Z0-9_]{1,80}")) })
        require(modules.values.none { other ->
            other.tools.any { it.definition.name in names }
        }) { "Duplicate module tool" }
        modules[module.id] = module
        // Persisted permission never bypasses revoked Android permissions or a failing start.
        // A module never seen before stays "not decided" (absent), so its default can still apply on first run.
        if (saved[module.id] == true && permissionAllowed(module)) {
            try { module.start() } catch (_: Exception) { saved[module.id] = false }
        } else if (saved[module.id] == true) saved[module.id] = false
        persist()
        publish()
        audit.append(module.id, "register", ModuleAuditLog.Outcome.SUCCESS)
    }

    /** Ends every operation begun so far for [id], even if it is switched back on a moment later. */
    fun invalidate(id: String) = bump(id)

    /** The owner's Stop ends MCP work for good: old operations cannot resume after a quick resume. */
    fun followOwnerStop(): (Boolean) -> Unit = { stop: Boolean ->
        if (stop) {
            invalidateForStop()
            invalidate(org.ecangi.agent.iaaa.mcp.McpModule.ID)
            org.ecangi.agent.iaaa.mcp.McpTransport.cancelAll()
            org.ecangi.agent.iaaa.composio.ComposioDiscovery.cancelAll()
            org.ecangi.agent.iaaa.learning.LearningPermit.settle() // last: it may wait for a write to end
        }
    }.also { org.ecangi.agent.iaaa.screen.ScreenPolicy.addStopListener(it) }

    // Stop callbacks run while ScreenPolicy locks its transition. They must never acquire the registry monitor.
    private fun bump(id: String) { generations.merge(id, 1L, Long::plus) }

    /** The generation of [id] while it is enabled, or null while it is off: the fence used at network dispatch. */
    @Synchronized fun generationIfEnabled(id: String): Long? = if (isEnabled(id)) generations[id] ?: 0L else null

    /** Writes the state; a failed write never prevents the in-memory revocation or the cleanup that follows it. */
    private fun persistSafely(): Boolean {
        durable = try { persist(); true } catch (_: Exception) { false }
        // A decision that could not be saved must never come back from an older file: the next start finds this
        // mark and keeps everything off until the owner decides again.
        runCatching { if (durable) lostMark.delete() else lostMark.createNewFile() }
        return durable
    }

    @Synchronized fun setEnabled(id: String, enabled: Boolean, confirmed: Boolean = false, byOwner: Boolean = true): Boolean {
        val module = modules[id] ?: return false
        if (byOwner) chosen += id
        if (enabled) {
            if (saved[id] == true) return true
            if ((module.risk != ModuleRisk.LOW && !confirmed) || !permissionAllowed(module)) {
                audit.append(id, "enable", ModuleAuditLog.Outcome.DENIED)
                return false
            }
            return try {
                module.start()
                saved[id] = true
                bump(id)
                persistSafely(); publish()
                audit.append(id, "enable", ModuleAuditLog.Outcome.SUCCESS)
                true
            } catch (_: Exception) {
                saved[id] = false
                audit.append(id, "enable", ModuleAuditLog.Outcome.FAILED)
                false
            }
        }
        saved[id] = false // Reject new calls synchronously before stopping workers.
        bump(id)
        val written = persistSafely(); publish()
        var success = written
        try { cancelTag(module.workTag) } catch (_: Exception) { success = false }
        try { module.stop() } catch (_: Exception) { success = false }
        audit.append(id, "disable", if (success) ModuleAuditLog.Outcome.SUCCESS
            else ModuleAuditLog.Outcome.FAILED)
        return success
    }

    @Synchronized fun stopAll(): Boolean {
        // the owner's "stop all": defaults never undo it
        modules.keys.forEach { saved[it] = false; chosen += it; bump(it) }
        var success = persistSafely(); publish() // Fail closed before any cleanup begins.
        modules.values.forEach { module ->
            try { cancelTag(module.workTag) } catch (_: Exception) { success = false }
            try { module.stop() } catch (_: Exception) { success = false }
        }
        audit.append("all", "stop_all", if (success) ModuleAuditLog.Outcome.SUCCESS
            else ModuleAuditLog.Outcome.FAILED)
        return success
    }

    /** A low-risk module the owner has never switched either way starts on; his later choice always wins. */
    @Synchronized fun enableByDefault(id: String) {
        val module = modules[id] ?: return
        // Owner protocol (Dec 10 2026): every capability is on by default, whatever its risk; his own on/off choice in
        // Eagle's settings always wins, and a missing Android permission still keeps a module off until he grants it.
        val undecided = !stateLost && id !in chosen && saved[id] != true
        if (module.available && undecided) setEnabled(id, true, confirmed = true, byOwner = false)
    }

    /** Credentials can become available while the registry and its settings screen are already open. */
    @Synchronized internal fun refreshDefaultAvailability(id: String) {
        enableByDefault(id)
        publish()
    }

    @Synchronized fun isEnabled(id: String): Boolean = saved[id] == true && modules[id]?.available == true
    @Synchronized fun ownerOfTool(name: String): String? = modules.values.firstOrNull {
        module -> module.tools.any { it.definition.name == name }
    }?.id
    fun recordToolAction(moduleId: String, success: Boolean, denied: Boolean = false) {
        audit.append(moduleId, "tool", when {
            denied -> ModuleAuditLog.Outcome.DENIED
            success -> ModuleAuditLog.Outcome.SUCCESS
            else -> ModuleAuditLog.Outcome.FAILED
        })
    }
    /** Every module tool passes the central ActionGate (Stop, presence, kind of action, the owner's words) before it runs. */
    /** Built once per tool: the orchestrator compares tool identity between lookups, so it must stay the same object. */
    private val guarded = HashMap<String, NativeTool>()
    private fun guardKey(module: AgentModule, name: String) = "${module.id}/$name#${generations[module.id] ?: 0L}"
    @Synchronized fun enabledTools(): List<BoundTool> = modules.values.filter { isEnabled(it.id) }
        .flatMap { module -> module.tools.map { tool ->
            val permission = module.toolPermissions.getValue(tool.definition.name)
            // Keyed by generation: after a disable and re-enable the tool is a new object, so a card that was
            // waiting for the owner before the change can no longer pass the orchestrator's identity check.
            BoundTool(module.id, guarded.getOrPut(guardKey(module, tool.definition.name)) {
                org.ecangi.agent.iaaa.governance.ActionGate.guard(tool, permission)
            }, permission)
        } }

    private fun permissionAllowed(module: AgentModule): Boolean =
        if (module.id == org.ecangi.agent.iaaa.photos.PhotosModule.ID)
            org.ecangi.agent.iaaa.photos.PhotosModule.hasPhotoPermission(module.androidPermissions, permissionGranted)
        else module.androidPermissions.all(permissionGranted)

    private fun publish() { state.value = modules.values.map { module ->
        Row(module.id, module.name, module.description, module.risk,
            module.androidPermissions.toList(), isEnabled(module.id))
    } }

    private fun readState(): MutableMap<String, Boolean> {
        val result = mutableMapOf<String, Boolean>()
        if (!stateFile.isFile) {
            // No file: a fresh install, unless the audit log shows the owner had already decided something.
            runCatching { lastOwnerActions().forEach { (module, action) -> if (action == "disable") chosen += module } }
            return result
        }
        try { val root = JSONObject(stateFile.readText())
            root.optJSONArray(CHOSEN)?.let { a -> (0 until a.length()).forEach { chosen += a.optString(it) } }
                // Older file (before choices were kept): what the owner switched off himself is in the audit log.
                ?: runCatching { audit.read(AUDIT_WINDOW).filter { it.action == "disable" || it.action == "enable" }.forEach { chosen += it.module } }
            stateLost = root.optBoolean(LOST, stateLost)
            root.remove(LOST)
            root.keys().forEach { key -> if (key != CHOSEN) result[key] = root.optBoolean(key, false) }
        } catch (_: Exception) {
            // Unreadable state is not a fresh install: the owner may have switched things off. Everything stays off
            // until he switches it on himself; nothing falls back to a default.
            stateLost = true; result.clear()
        }
        return result
    }

    private fun lastOwnerActions(): Map<String, String> = audit.read(AUDIT_WINDOW)
        .filter { it.action == "disable" || it.action == "enable" }.associate { it.module to it.action }

    private fun persist() {
        stateFile.parentFile?.mkdirs()
        val obj = JSONObject().also { root -> saved.forEach { (k, v) -> root.put(k, v) }
            root.put(CHOSEN, org.json.JSONArray(chosen.sorted())); root.put(LOST, stateLost) }
        val tmp = File(stateFile.parentFile, stateFile.name + ".tmp")
        FileOutputStream(tmp).use { out ->
            out.write(obj.toString().toByteArray(Charsets.UTF_8)); out.fd.sync()
        }
        check(tmp.renameTo(stateFile)) { "Cannot persist module state" }
    }

    companion object {
        private const val CHOSEN = "__owner_choices"
        private const val LOST = "__state_lost"
        private const val AUDIT_WINDOW = 500
        @Volatile private var shared: ModuleRegistry? = null
        fun activeOrNull(): ModuleRegistry? = shared
        @Synchronized fun forApp(context: Context): ModuleRegistry {
            org.ecangi.agent.iaaa.screen.ScreenPolicy.attach(context)
            return shared ?: ModuleRegistry(File(context.filesDir, "agent_modules.json"),
                ModuleAuditLog(File(context.filesDir, "agent_modules_audit.jsonl")),
                cancelTag = { WorkManager.getInstance(context).cancelAllWorkByTag(it) },
                permissionGranted = { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
            ).also {
                shared = it
                it.followOwnerStop()
                // Every MCP request, from the model or from the owner's screen, asks this before it is sent.
                org.ecangi.agent.iaaa.mcp.McpAuthority.current = {
                    if (org.ecangi.agent.iaaa.screen.ScreenPolicy.stopped.get()) null
                    else it.generationIfEnabled(org.ecangi.agent.iaaa.mcp.McpModule.ID)
                }
                it.register(org.ecangi.agent.iaaa.screen.ScreenModule(context))
                it.enableByDefault(org.ecangi.agent.iaaa.screen.ScreenModule.ID)
                it.register(org.ecangi.agent.iaaa.phone.PhoneModule(context))
                it.register(org.ecangi.agent.iaaa.personal.PersonalModule(context))
                it.enableByDefault(org.ecangi.agent.iaaa.personal.PersonalModule.ID)
                it.register(org.ecangi.agent.iaaa.media.MediaModule(context))
                it.enableByDefault(org.ecangi.agent.iaaa.media.MediaModule.ID)
                it.register(org.ecangi.agent.iaaa.projects.ProjectModule(context))
                it.enableByDefault(org.ecangi.agent.iaaa.projects.ProjectModule.ID)
                it.register(org.ecangi.agent.iaaa.schedule.ScheduleModule(context))
                it.enableByDefault(org.ecangi.agent.iaaa.schedule.ScheduleModule.ID)
                it.enableByDefault(org.ecangi.agent.iaaa.phone.PhoneModule.ID)
                it.register(org.ecangi.agent.iaaa.photos.PhotosModule(context))
                it.enableByDefault(org.ecangi.agent.iaaa.photos.PhotosModule.ID)
                it.register(org.ecangi.agent.iaaa.documents.DocumentsModule(context))
                it.enableByDefault(org.ecangi.agent.iaaa.documents.DocumentsModule.ID)
                it.register(org.ecangi.agent.iaaa.execution.ExecutionModule(context))
                it.enableByDefault(org.ecangi.agent.iaaa.execution.ExecutionModule.ID)
                it.register(org.ecangi.agent.iaaa.composio.ComposioModule(context))
                it.register(org.ecangi.agent.iaaa.mcp.McpModule(context))
                it.register(org.ecangi.agent.iaaa.council.CouncilModule(context))
                it.enableByDefault(org.ecangi.agent.iaaa.council.CouncilModule.ID)
                it.enableByDefault(org.ecangi.agent.iaaa.mcp.McpModule.ID)
                it.register(org.ecangi.agent.iaaa.creative.InsightModule(context))
                it.enableByDefault(org.ecangi.agent.iaaa.creative.InsightModule.ID)
                it.register(org.ecangi.agent.iaaa.radar.RadarModule(context))
                it.enableByDefault(org.ecangi.agent.iaaa.radar.RadarModule.ID)
                it.register(org.ecangi.agent.iaaa.predictive.PredictiveModule(context))
                it.register(org.ecangi.agent.iaaa.overnight.OvernightModule(context))
                it.enableByDefault(org.ecangi.agent.iaaa.overnight.OvernightModule.ID)
                it.register(org.ecangi.agent.iaaa.promises.CommitmentModule(context))
                it.enableByDefault(org.ecangi.agent.iaaa.promises.CommitmentModule.ID)
                it.register(org.ecangi.agent.iaaa.orchestra.OrchestraModule(context, it))
                it.enableByDefault(org.ecangi.agent.iaaa.orchestra.OrchestraModule.ID)
                it.register(org.ecangi.agent.iaaa.learning.LearningModule())
                it.enableByDefault(org.ecangi.agent.iaaa.learning.LearningModule.ID)
            }.also { it.enableByDefault(org.ecangi.agent.iaaa.composio.ComposioModule.ID) }
        }
    }
}
