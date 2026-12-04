package org.ecangi.agent.voice.live

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Session-local UI only. No export, notification content, speech or provider dispatch. */
internal data class LiveTaskRow(
    val id: Long, val request: String, val state: String, val localResult: String?, val background: Boolean = false
) {
    val label get() = when (state) {
        "QUEUED" -> "في الانتظار"
        "RUNNING" -> "قيد التنفيذ"
        "CANCELLING" -> "جارٍ الإلغاء"
        "CANCELLED" -> "أُلغيت، ولا يعني ذلك التراجع عن إجراء سبق"
        "TIMED_OUT" -> "انتهت المهلة ولم يُثبت الاكتمال"
        "FAILED" -> "تعذّر الإكمال أو التحقق من النتيجة"
        "COMPLETED" -> "النتيجة جاهزة"
        else -> "الحالة غير معروفة"
    }
    val backgroundFinished get() = background && state in setOf("COMPLETED", "FAILED", "CANCELLED", "TIMED_OUT")
    val title get() = "المهمة رقم $id · $label"
    val displayResult get() = localResult?.takeIf { state == "COMPLETED" && it.isNotBlank() }
}

internal class LiveTaskPanel(private val owner: Activity, parent: LinearLayout) {
    private val rows = LinearLayout(owner).apply { orientation = LinearLayout.VERTICAL }
    private var resultDialog: AlertDialog? = null
    init { parent.addView(rows) }

    fun render(items: List<LiveTaskRow>) {
        rows.removeAllViews()
        rows.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        if (items.isEmpty()) {
            resultDialog?.dismiss()
            return
        }
        rows.addView(label(owner, "مهام الجلسة الصوتية (محلية حتى إيقاف الجلسة)"))
        // Latest first; each recent request has a separate visible state and a direct result route.
        items.asReversed().forEach { row ->
            rows.addView(label(owner, row.title + "\n" + row.request.take(120)))
            row.displayResult?.let { result ->
                rows.addView(label(owner, result.take(220) + if (result.length > 220) "…" else ""))
                rows.addView(Button(owner).apply {
                    text = "نتيجة المهمة رقم " + row.id
                    setOnClickListener {
                        resultDialog?.dismiss()
                        resultDialog = AlertDialog.Builder(owner).setTitle(row.title)
                            .setMessage(result).setPositiveButton("إغلاق", null).create().also {
                                it.show()
                                it.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                            }
                    }
                })
            }
        }
    }

    private fun label(context: Context, message: String) =
        TextView(context).apply { text = message; textSize = 16f }
}
