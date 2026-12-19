package org.ecangi.agent.voice.live

import com.google.firebase.ai.type.FunctionCallPart
import com.google.firebase.ai.type.FunctionResponsePart
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.concurrent.atomic.AtomicInteger

/** The receiver submits batches; a distinct worker executes and returns matched IDs in order. */
internal class LiveToolPump(
    private val handle: suspend (FunctionCallPart) -> FunctionResponsePart,
    private val send: suspend (List<FunctionResponsePart>) -> Unit,
    private val changed: (Boolean) -> Unit = {}
) {
    private val batches = Channel<List<FunctionCallPart>>(8)
    private val count = AtomicInteger(0)
    private val lock = Any()
    private val cancelled = mutableSetOf<String>()
    private val running = mutableMapOf<String, Job>()
    private var closed = false
    val busy get() = count.get() > 0

    fun submit(calls: List<FunctionCallPart>) {
        if (calls.isEmpty()) return
        if (count.incrementAndGet() == 1) changed(true)
        if (!batches.trySend(calls.distinctBy { it.id ?: it }).isSuccess) {
            if (count.decrementAndGet() == 0) changed(false)
            error("LIVE_TOOL_QUEUE_FULL")
        }
    }

    fun cancel(ids: List<String>) {
        synchronized(lock) {
            cancelled.addAll(ids)
            ids.forEach { running[it]?.cancel() }
        }
    }
    private fun cancelled(id: String?): Boolean = synchronized(lock) { closed || (id != null && id in cancelled) }

    suspend fun run() {
        for (batch in batches) {
            try {
                val results = mutableListOf<FunctionResponsePart>()
                for (call in batch) {
                    if (cancelled(call.id)) continue
                    supervisorScope {
                        val work = async(start = CoroutineStart.LAZY) {
                            try { handle(call) }
                            catch (e: CancellationException) { throw e }
                            catch (_: Exception) { failure(call, "CORE_UNAVAILABLE") }
                        }
                        val allowed = synchronized(lock) {
                            if (cancelled(call.id)) false
                            else { call.id?.let { running[it] = work }; true }
                        }
                        if (!allowed) { work.cancel(); return@supervisorScope }
                        try {
                            val result = work.await()
                            if (!cancelled(call.id)) {
                                results += if (result.id == call.id && result.name == call.name) result
                                else failure(call, "INVALID_CORE_RESPONSE")
                            }
                        } catch (e: CancellationException) {
                            currentCoroutineContext().ensureActive()
                            // A local cancellation is not a cancellation from Gemini.
                            if (!cancelled(call.id)) results += failure(call, "CORE_CANCELLED",
                                "توقّف الطلب قبل تأكيد النتيجة. تحقّق مما حدث قبل إعادة المحاولة.")
                        } finally { synchronized(lock) { call.id?.let { running.remove(it) } } }
                    }
                }
                val ready = results.filterNot { cancelled(it.id) }
                if (ready.isNotEmpty()) send(ready)
            } finally { if (count.decrementAndGet() == 0) changed(false) }
        }
    }

    fun close() = synchronized(lock) {
        closed = true
        batches.cancel()
        running.values.toList().forEach { it.cancel() }
    }

    companion object {
        fun failure(call: FunctionCallPart, status: String, answer: String = "") = FunctionResponsePart(
            call.name, JsonObject(mapOf("status" to JsonPrimitive(status), "answer" to JsonPrimitive(answer))), call.id)
    }
}
