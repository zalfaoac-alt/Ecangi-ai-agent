package org.ecangi.agent.cleanv2.components

import android.app.DatePickerDialog
import android.app.Dialog
import android.app.TimePickerDialog
import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseStatus
import org.ecangi.agent.iaaa.promises.PromiseStore
import org.ecangi.agent.iaaa.schedule.ScheduleModule
import org.ecangi.agent.iaaa.schedule.ScheduleReceipt
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/** One foreground picker. Its callbacks cannot schedule anything after close or the owner's Stop. */
internal class PromisesReminder(private val context: Context) {
    internal data class Request(
        val record: PromiseRecord,
        val beirutTime: LocalDateTime,
        val deviceMinute: LocalDateTime,
        val deviceZone: ZoneId,
        val generation: Long,
        val moduleGeneration: ModuleRegistry.OperationGeneration? = null
    )
    private val generation = AtomicLong()
    private val onStop: (Boolean) -> Unit = { if (it) generation.incrementAndGet() }
    private var dialog: Dialog? = null

    fun attach() { ScreenPolicy.addStopListener(onStop) }

    fun close() {
        generation.incrementAndGet()
        ScreenPolicy.removeStopListener(onStop)
        dialog?.dismiss()
        dialog = null
    }

    fun choose(
        record: PromiseRecord,
        registry: ModuleRegistry?,
        show: (PromisesNotice) -> Unit,
        onRequest: (Request) -> Unit
    ) {
        val admitted = lease(registry)
        if (admitted == null) {
            show(PromisesNotice(R.string.promises_module_unavailable))
            return
        }
        dialog?.dismiss()
        val token = generation.incrementAndGet()
        val today = LocalDate.now(PromisesPresentation.beirut)
        val initial = record.due?.takeIf { it >= today } ?: today
        val title = context.getString(R.string.promises_reminder_time)
        dialog = DatePickerDialog(context, { _, year, month, day ->
            if (generation.get() == token && lease(registry) == admitted && !ScreenPolicy.stopped.get()) {
                dialog = TimePickerDialog(context, { _, hour, minute ->
                    if (generation.get() == token && lease(registry) == admitted && !ScreenPolicy.stopped.get()) {
                        val at = LocalDate.of(year, month + 1, day).atTime(hour, minute)
                        val zone = ZoneId.systemDefault()
                        val target = PromisesPresentation.reminderMinute(at, zone)
                        if (target == null || !target.isAfter(LocalDateTime.now(zone))) {
                            show(PromisesNotice(R.string.promises_reminder_invalid))
                        } else {
                            onRequest(Request(record, at, target, zone, token, admitted))
                        }
                    }
                }, 9, 0, false).apply { setTitle(title); show() }
            }
        }, initial.year, initial.monthValue - 1, initial.dayOfMonth).apply { setTitle(title); show() }
    }

    suspend fun register(request: Request, store: PromiseStore, registry: ModuleRegistry?): PromisesNotice =
        withContext(Dispatchers.IO + PhoneIntents.Owner("Promises reminder button")) {
            ScreenPolicy.stoppable {
                val admitted = request.moduleGeneration
                if (admitted == null || lease(registry) != admitted) {
                    return@stoppable PromisesNotice(R.string.promises_module_unavailable)
                }
                val current = store.load().singleOrNull { it.id == request.record.id }
                val tool = registry?.enabledTools()?.singleOrNull {
                    it.moduleId == ScheduleModule.ID && it.tool.definition.name == "remind_at"
                }?.tool
                val job = currentCoroutineContext()
                fun active() {
                    job.ensureActive()
                    if (!mayDispatch(request, current, generation.get(), ScreenPolicy.stopped.get(),
                            lease(registry) == admitted, ZoneId.systemDefault())) {
                        throw CancellationException("Promise reminder scope changed")
                    }
                }
                if (tool == null || !store.reserveReminder(request.record, request.beirutTime, ::active)) {
                    return@stoppable PromisesNotice(R.string.promises_reminder_unconfirmed)
                }
                active()
                val pin = ScheduleReceipt.PinnedReminder(request.deviceMinute.atZone(request.deviceZone))
                val receipt = withContext(pin) { JSONObject(tool.execute(arguments(request))) }
                val notice = outcome(request, receipt)
                if (notice.resource != R.string.promises_reminder_unconfirmed) {
                    store.linkReminder(request.record.id, request.beirutTime, receipt.getString("id"))
                }
                notice
            }
        }

    private fun lease(registry: ModuleRegistry?): ModuleRegistry.OperationGeneration? =
        registry?.takeIf { ModuleRegistry.activeOrNull() === it }?.operationGeneration(ScheduleModule.ID)

    companion object {
        private val englishTime = DateTimeFormatter.ofPattern("EEE dd MMM uuuu, h:mm a", Locale.ENGLISH)

        fun mayDispatch(
            request: Request,
            current: PromiseRecord?,
            generation: Long,
            stopped: Boolean,
            enabled: Boolean,
            deviceZone: ZoneId
        ): Boolean = enabled && !stopped && request.generation == generation && request.deviceZone == deviceZone &&
            current?.status == PromiseStatus.OPEN && current == request.record

        private fun arguments(request: Request): JSONObject = JSONObject()
            .put("when", request.deviceMinute.toString()).put("text", request.record.what)

        fun outcome(request: Request, receipt: JSONObject): PromisesNotice {
            val actual = ScheduleReceipt.recordedReminder(receipt)
            val registration = receipt.optString("alarm_registration")
            if (!ScheduleReceipt.matches("remind_at", receipt, arguments(request)) ||
                actual?.time != request.deviceMinute.toString() || actual.zone != request.deviceZone.id ||
                actual.pinnedInstant != request.deviceMinute.atZone(request.deviceZone).toInstant() ||
                registration !in setOf("exact", "inexact")) {
                return PromisesNotice(R.string.promises_reminder_unconfirmed)
            }
            val message = when {
                receipt.has("notification_block_reason") -> R.string.promises_reminder_notifications
                registration == "inexact" -> R.string.promises_reminder_late
                else -> R.string.promises_reminder_saved
            }
            return PromisesNotice(message, detail = request.beirutTime.format(englishTime) + " (Asia/Beirut)")
        }
    }
}
