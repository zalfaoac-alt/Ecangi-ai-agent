package org.ecangi.agent.cleanv2

import android.content.Context
import org.ecangi.agent.iaaa.SourceLedger
import java.io.File

/** Temporary chat does not borrow the saved conversation's data, ledger or device permissions. */
object TemporaryChat : kotlin.coroutines.AbstractCoroutineContextElement(TemporaryChat.Key) {
    object Key : kotlin.coroutines.CoroutineContext.Key<TemporaryChat>

    fun saved(sessionId: String, temporaryId: String?): Boolean = sessionId != temporaryId

    private val allowed = setOf("arithmetic", "get_time", "web_search", "read_web_page", "think_deeply",
        "understand_request", "check_link")
    internal fun permitsTool(name: String): Boolean = name in allowed

    private var activeLedger: SourceLedger? = null
    @Synchronized internal fun ledger(context: Context): SourceLedger =
        activeLedger ?: SourceLedger(context.cacheDir, memoryOnly = true).also { activeLedger = it }

    @Synchronized fun clear(context: Context) {
        activeLedger = null
        // Clean up legacy releases' scratch metadata. New temporary ledgers never write a file.
        runCatching { File(context.cacheDir, "temporary-chat").deleteRecursively() }
    }

    val ATTACHMENTS_UNAVAILABLE get() =
        tr("لا تُستورد الملفات في المحادثة المؤقتة. افتح محادثة عادية إذا أردت إرفاق ملف.")
    val BANNER get() = tr("🕶 محادثة مؤقتة: لا تُحفظ ولا تدخل الذاكرة")
}
