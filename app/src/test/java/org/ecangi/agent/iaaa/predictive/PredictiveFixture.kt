package org.ecangi.agent.iaaa.predictive

import android.content.SharedPreferences
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.creative.FeedbackStore
import org.ecangi.agent.iaaa.creative.InMemoryFeedbackStore
import org.ecangi.agent.iaaa.creative.InsightModule
import org.ecangi.agent.iaaa.modules.AgentModule
import org.ecangi.agent.iaaa.modules.ModuleAuditLog
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.notice.NoticeResult
import org.ecangi.agent.iaaa.notice.NoticeOutcome
import org.ecangi.agent.iaaa.modules.ModuleRisk
import org.ecangi.agent.iaaa.radar.RadarModule
import org.ecangi.agent.iaaa.radar.RadarStateStore
import java.io.File
import java.lang.reflect.Proxy
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** In-memory preferences whose writes can be made to fail, like a full or damaged disk. */
internal class FakePrefs {
    val values = mutableMapOf<String, Any?>()
    var writable = true
    val prefs: SharedPreferences = proxy(SharedPreferences::class.java) { name, args ->
        if (name == "edit") editor() else values[args[0]] ?: args[1]
    }

    private fun editor(): SharedPreferences.Editor {
        val pending = values.toMutableMap()
        lateinit var editor: SharedPreferences.Editor
        editor = proxy(SharedPreferences.Editor::class.java) { name, args ->
            when (name) {
                "commit" -> writable.also { if (it) replace(pending) }
                "remove" -> { pending.remove(args[0]); editor }
                else -> { pending[args[0] as String] = args[1]; editor }
            }
        }
        return editor
    }

    private fun replace(next: Map<String, Any?>) {
        values.clear()
        values.putAll(next)
    }

    private fun <T> proxy(type: Class<T>, call: (String, Array<Any?>) -> Any?): T =
        type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
            call(method.name, args ?: emptyArray())
        })
}

internal class FakeDevice : PredictiveDevice {
    val log = mutableListOf<String>()
    var allowed = true
    var restoring = false
    override fun schedule(token: String, replace: Boolean) { log += if (replace) "replace" else "keep" }
    override fun cancelWork() { log += "cancel-work" }
    override fun cancelAlert() { log += "cancel-alert" }
    /** Runs inside the publication fence, before the alert is reserved. */
    var whenAsked: () -> Unit = {}
    override fun alertsAllowed() = allowed.also { whenAsked() }
    var rejectAlertBeforeDispatch = false
    var alertAttempts = 0
    var loseAlertReceipt = false
    override fun postAlert(): NoticeResult {
        alertAttempts++
        if (rejectAlertBeforeDispatch) return NoticeResult(NoticeOutcome.BLOCKED, "synthetic channel refusal")
        log += "alert"
        if (loseAlertReceipt) throw IllegalStateException("synthetic receipt lost after delivery")
        return NoticeResult(NoticeOutcome.POSTED)
    }
    override fun restorePending() = restoring
}

internal class FakeEvidence : PredictiveEvidence {
    val feedback: FeedbackStore = InMemoryFeedbackStore()
    var promiseReads = 0
    var promises: (Int) -> List<Signal>? = { emptyList() }
    var radar: () -> List<Signal>? = { emptyList() }
    var memoryReady = true
    var duringReview: () -> Unit = {}
    /** Stands for the saved changes of the commitments file. */
    var changes = 0L
    var followed = false
    override fun commitmentsFollowed() = followed
    var source = java.util.concurrent.atomic.AtomicLong()
    /** Runs after each comparison of the sources; the second one is inside the publication fence. */
    var whenCompared: () -> Unit = {}
    override fun revision() = listOf(changes, source.get(), RadarStateStore.revision.get()).also { whenCompared() }
    override fun promises(now: Instant) = promises.invoke(++promiseReads)
    var radarPartial = false
    var radarRead: () -> RadarRead? = { radar.invoke()?.let { RadarRead(it, radarPartial) } }
    override fun radar(now: Instant, zone: ZoneId) = radarRead.invoke()
    override suspend fun review(block: suspend (FeedbackStore) -> PredictionBatch): PredictionBatch? {
        duringReview()
        return if (memoryReady) block(feedback) else null
    }
    override fun record(block: suspend (FeedbackStore) -> Unit): Boolean {
        if (memoryReady) runBlocking { block(feedback) }
        return memoryReady
    }
}

internal class SourceModule(override val id: String) : AgentModule {
    override val name = id
    override val description = id
    override val risk = ModuleRisk.LOW
    override val androidPermissions = emptyList<String>()
    override val tools = emptyList<NativeTool>()
    override val toolPermissions = emptyMap<String, ToolPermission>()
    override fun start() = Unit
    override fun stop() = Unit
}

/** The real runtime, consent store and module registry over in-memory phone effects. */
internal class PredictiveFixture(private val dir: File) {
    val prefs = FakePrefs()
    val marker = File(dir, "revoked")
    val device = FakeDevice()
    val evidence = FakeEvidence()
    val registry = ModuleRegistry(File(dir, "state.json"), ModuleAuditLog(File(dir, "audit.jsonl")))
    var now: () -> Instant = Instant::now
    var runtime = open()

    init {
        registry.register(PredictiveModule(runtime))
        listOf(InsightModule.ID, PROMISES_SOURCE, RadarModule.ID).forEach { registry.register(SourceModule(it)) }
        registry.rows.value.forEach { check(registry.setEnabled(it.id, true, confirmed = true)) }
    }

    /** A new process over the same saved state. */
    fun open() = PredictiveRuntime(
        PredictiveConsentStore(prefs.prefs, marker), device, evidence, { now() }) { registry }
    fun consent(promises: Boolean = true, radar: Boolean = false, daily: Boolean = false): String {
        check(runtime.configure(registry, promises, radar, daily))
        return runtime.consent.value.token
    }
    suspend fun scan(token: String = runtime.consent.value.token, background: Boolean = false) =
        runtime.scan(registry, token, background)

    companion object {
        fun signal(id: String, day: Long = 1): Signal {
            val seen = Instant.now().minusSeconds(60)
            return Signal(id, SignalKind.OWNER_COMMITMENT, "Document $id",
                LocalDate.now(ZoneId.of("Asia/Beirut")).plusDays(day), seen, 80,
                listOf(SignalEvidence("ref:$id", "Quote $id", seen, EvidenceKind.RECORDED)))
        }
    }
}
