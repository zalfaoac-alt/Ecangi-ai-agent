package org.ecangi.agent.iaaa.deepmemory

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Local, content-free notices: a failure is never confused with a skipped operation or a completed turn. */
internal class MemoryDisclosures {
    enum class Operation { HISTORY, FACTS, SUMMARY, BACKUP }
    private val failed = MutableStateFlow(emptyMap<Operation, Set<String>>())
    val failures = failed.asStateFlow()

    fun report(operation: Operation, success: Boolean?, key: String = "") {
        if (success == null) return
        failed.update { old ->
            val keys = old[operation].orEmpty()
            val next = if (success) keys - key else keys + key
            if (next.isEmpty()) old - operation else old + (operation to next)
        }
    }

    companion object {
        val shared = MemoryDisclosures()

        fun notice(failed: Set<Operation>): String = buildList {
            if (Operation.HISTORY in failed)
                add("تعذّر حفظ سجل المحادثات. قد تبقى الرسائل الجديدة على الشاشة فقط.")
            if (Operation.FACTS in failed)
                add("تعذّر حفظ بعض المعلومات الجديدة في الذاكرة.")
            if (Operation.SUMMARY in failed)
                add("تعذّر تحديث ملخص إحدى المحادثات. قد لا يتذكر Eagle جزءاً من سياقها القديم.")
            if (Operation.BACKUP in failed)
                add("تعذّر التحقق من نسخة احتياطية جديدة. لم تُستبدل أي نسخة سابقة.")
        }.joinToString("\n")

        /** A skipped update is not a failure; never turn Stop/cancellation into a storage incident. */
        suspend fun outcome(work: suspend () -> Boolean?): Boolean? = try {
            work()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }

        fun savedSummary(covered: Int, generated: String?, readBack: SessionSummaries.Summary?): Boolean =
            !generated.isNullOrBlank() && readBack == SessionSummaries.Summary(covered,
                generated.trim().take(SessionSummaries.MAX_CHARS))
    }
}
