package org.ecangi.agent.voice.live

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.view.WindowManager
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import java.io.Reader

/** File selection, bounded import and debug token UI; session ownership stays in MainActivity. */
internal class LiveConfigUi(
    private val activity: Activity,
    private val status: TextView,
    private val onImport: (() -> String) -> Unit
) {
    fun chooseFile(alternative: Boolean) {
        status.text = "اختر ملف google-services.json من Downloads."
        Toast.makeText(activity, "فتح مدير الملفات…", Toast.LENGTH_SHORT).show()
        try {
            val intent = Intent(if (alternative) Intent.ACTION_GET_CONTENT else Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivityForResult(if (alternative) Intent.createChooser(intent, "اختر ملف الإعدادات") else intent, 10)
        } catch (e: Exception) {
            status.text = "E01: تعذر فتح مدير الملفات (${e.javaClass.simpleName}). جرّب الزر البديل أو اللصق."
        }
    }

    fun pasteConfig() {
        val input = EditText(activity).apply {
            hint = "محتوى JSON بالكامل"
            minLines = 4
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        val dialog = AlertDialog.Builder(activity).setTitle("استيراد خاص")
            .setMessage("افتح ملف الإعدادات في محرر نصوص وانسخ محتواه بالكامل. لا ترسله إلى أي شخص.")
            .setView(input).setPositiveButton("استيراد") { _, _ ->
                val raw = input.text.toString()
                input.text.clear()
                onImport { raw }
            }
            .setNegativeButton("إلغاء") { _, _ -> input.text.clear() }.create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.show()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != 10) return
        if (resultCode != Activity.RESULT_OK) {
            status.text = "E02: لم يُستلم ملف (أُلغي الاختيار). جرّب مدير الملفات البديل."
            return
        }
        val uri = data?.data
        if (uri == null) {
            status.text = "E02: مدير الملفات لم يرسل مسار الملف. جرّب الطريقة البديلة."
            return
        }
        onImport {
            activity.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                readConfig(reader)
            } ?: error("File unavailable")
        }
    }

    fun showDebugToken(configured: FirebaseApp?) {
        configured ?: return
        // Debug SDK stores its generated token in private preferences. This lab-only
        // compatibility path is not a public SDK contract; ADB Logcat is the fallback.
        status.text = "جارٍ تجهيز رمز الاختبار…"
        FirebaseAppCheck.getInstance(configured).getAppCheckToken(false).addOnCompleteListener {
            if (activity.isFinishing || activity.isDestroyed) return@addOnCompleteListener
            val token = activity.getSharedPreferences(
                "com.google.firebase.appcheck.debug.store.${configured.persistenceKey}",
                Context.MODE_PRIVATE
            ).getString("com.google.firebase.appcheck.debug.DEBUG_SECRET", null)
            if (token.isNullOrBlank()) {
                status.text = "لم يظهر الرمز. استخدم Logcat المحلي أو أعد المحاولة."
                return@addOnCompleteListener
            }
            status.text = if (it.isSuccessful) "تم التحقق من App Check." else "سجّل الرمز في Firebase ثم أعد المحاولة."
            val dialog = AlertDialog.Builder(activity).setTitle("رمز اختبار سري")
                .setMessage("انسخ الرمز إلى Firebase فقط. لا ترسله أو تنشره.")
                .setPositiveButton("نسخ الرمز") { _, _ ->
                    val clip = ClipData.newPlainText("App Check debug", token)
                    if (Build.VERSION.SDK_INT >= 33) {
                        clip.description.extras = PersistableBundle().apply {
                            putBoolean("android.content.extra.IS_SENSITIVE", true)
                        }
                    }
                    activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                }
                .setNegativeButton("إغلاق", null).create()
            dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            dialog.show()
            dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    companion object {
        internal fun readConfig(reader: Reader): String {
            val buffer = CharArray(4096)
            val out = StringBuilder()
            while (true) {
                val n = reader.read(buffer)
                if (n < 0) break
                out.append(buffer, 0, n)
                require(out.length <= 65536)
            }
            return out.toString()
        }
    }
}
