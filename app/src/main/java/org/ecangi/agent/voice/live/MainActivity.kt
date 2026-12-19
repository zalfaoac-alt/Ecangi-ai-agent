package org.ecangi.agent.voice.live

import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import android.Manifest
import android.app.AlertDialog
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Button
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.Toast
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.ai.type.*
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import java.io.File

@OptIn(PublicPreviewAPI::class)
class MainActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observing: Job? = null
    private var starting = false
    private val active get() = LiveVoiceService.state.value.active
    private var app: FirebaseApp? = null
    private lateinit var status: TextView
    private lateinit var configUi: LiveConfigUi
    private lateinit var transcript: TextView
    private lateinit var metrics: TextView
    private lateinit var start: Button
    private lateinit var stop: Button
    private lateinit var importButton: Button
    private lateinit var tokenButton: Button
    private lateinit var alternativeButton: Button
    private lateinit var pasteButton: Button
    private var importing = false
    private lateinit var languagePicker: Spinner
    private lateinit var bufferPicker: Spinner
    private lateinit var voicePicker: Spinner
    private val configFile get() = File(noBackupFilesDir, "lab-config.json")
    private val modelName = "gemini-3.1-flash-live-preview"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        org.ecangi.agent.iaaa.screen.ScreenPolicy.attach(this)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (20 * resources.displayMetrics.density).toInt()
            setPadding(p, p, p, p)
        }
        fun label(value: String, size: Float = 16f): TextView =
            TextView(this).apply { text = value; textSize = size; column.addView(this) }
        fun button(value: String, action: () -> Unit): Button =
            Button(this).apply { text = value; setOnClickListener { action() }; column.addView(this) }
        label("Eagle AI — المحادثة الصوتية", 24f)
        label("الصوت يرسل إلى Google. طلبات Eagle وإرسال نتائجها للنطق يتطلبان موافقتك على الشاشة.")
        label(modelName, 13f)
        fun picker(options: List<String>, selected: Int): Spinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, options)
            setSelection(selected)
            column.addView(this)
        }
        label("لغة المحادثة")
        languagePicker = picker(listOf("لبنانية عامة — تجريبية", "العربية الفصحى"), 0)
        label("الصوت")
        voicePicker = picker(listOf("Sulafat — أنثوي دافئ", "Vindemiatrix — أنثوي لطيف", "صوت Google الأصلي"), 0)
        label("تشغيل الصوت")
        bufferPicker = picker(listOf(
            "إعداد Google الأصلي", "استقرار — 500ms", "شبكة ضعيفة — 1000ms",
            "شبكة ضعيفة جداً — 1500ms", "استقرار إضافي — 2000ms", "أقصى استقرار تجريبي — 3000ms"
        ), 0)
        status = label("استورد ملف إعدادات Firebase.")
        configUi = LiveConfigUi(this, status, ::importRaw)
        importButton = button("اختيار google-services.json") { configUi.chooseFile(false) }
        alternativeButton = button("اختيار من مدير الملفات — بديل") { configUi.chooseFile(true) }
        pasteButton = button("لصق محتوى ملف JSON — بديل") { configUi.pasteConfig() }
        tokenButton = button("رمز App Check الخاص بالاختبار") { configUi.showDebugToken(app) }
        start = button("بدء المحادثة الصوتية") {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) begin()
            else AlertDialog.Builder(this).setTitle("أذونات الصوت")
                .setMessage("يحتاج Eagle إلى الميكروفون ليسمعك، وإلى الإشعارات ليبقى الصوت يعمل وأنت في تطبيق آخر. سيطلب أندرويد الإذنين الآن.")
                .setPositiveButton("متابعة") { _, _ ->
                    val wanted = if (android.os.Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
                    else arrayOf(Manifest.permission.RECORD_AUDIO)
                    requestPermissions(wanted, 20)
                }.setNegativeButton("إلغاء", null).show()
        }
        stop = button("إيقاف الميكروفون والمحادثة") { halt() }
        metrics = label("القياسات: —")
        transcript = label("النص المؤقت: —")
        setContentView(ScrollView(this).apply { addView(column) })
        DeviceKey.init(this)
        if (configFile.exists()) {
            try { configure(LabConfig.parse(LabConfigStore.read(configFile))) }
            catch (e: Exception) { status.text = "E04: تعذرت تهيئة الإعداد المحفوظ (${e.javaClass.simpleName}). أعد الاستيراد." }
        }
        refresh()
    }

    private fun configure(c: LabConfig) {
        val configured = FirebaseApp.getApps(this).firstOrNull { it.name == FirebaseApp.DEFAULT_APP_NAME }
            ?: FirebaseApp.initializeApp(this, FirebaseOptions.Builder()
                .setProjectId(c.project).setApplicationId(c.appId)
                .setApiKey(c.apiKey).setGcmSenderId(c.sender).build())
        require(configured.options.projectId == c.project && configured.options.applicationId == c.appId &&
            configured.options.apiKey == c.apiKey)
        FirebaseAppCheck.getInstance(configured)
            .installAppCheckProviderFactory(DebugAppCheckProviderFactory.getInstance())
        app = configured
        status.text = "الإعداد جاهز. سجّل رمز App Check ثم ابدأ."
    }

    @Deprecated("Used for a small standalone test Activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        configUi.onActivityResult(requestCode, resultCode, data)
    }

    private fun importRaw(read: () -> String) {
        if (importing || active || starting) return
        importing = true
        refresh()
        status.text = "قراءة الملف…"
        scope.launch {
            var stage = "E03: قراءة الملف"
            try {
                val raw = withContext(Dispatchers.IO) { read() }
                stage = "E04: التحقق من JSON واسم الحزمة"
                status.text = "التحقق من إعدادات Firebase…"
                val config = LabConfig.parse(raw)
                stage = "E05: تهيئة Firebase وApp Check"
                status.text = "تهيئة Firebase وApp Check…"
                configure(config)
                stage = "E06: حفظ الإعدادات محلياً"
                withContext(Dispatchers.IO) {
                    LabConfigStore.write(configFile, raw)
                }
                status.text = "تم استيراد الإعدادات بنجاح. الخطوة التالية: رمز App Check."
                Toast.makeText(this@MainActivity, "تم استيراد الإعدادات", Toast.LENGTH_LONG).show()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                status.text = "$stage — ${e.javaClass.simpleName}. جرّب الطريقة البديلة أو أرسل صورة هذه الرسالة."
                Toast.makeText(this@MainActivity, "تعذر الاستيراد — راجع رسالة الحالة", Toast.LENGTH_LONG).show()
            } finally {
                importing = false
                refresh()
            }
        }
    }

    private fun refresh() {
        val busy = active || starting || importing
        start.isEnabled = app != null && !busy
        stop.isEnabled = active || starting
        tokenButton.isEnabled = app != null && !busy
        importButton.isEnabled = !busy
        alternativeButton.isEnabled = !busy
        pasteButton.isEnabled = !busy
        languagePicker.isEnabled = !busy
        bufferPicker.isEnabled = !busy
        voicePicker.isEnabled = !busy
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val micGranted = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (requestCode == 20 && micGranted) begin(askAgain = false)
        else if (requestCode == 20) status.text = "إذن الميكروفون مطلوب."
        else if (requestCode == 21 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) begin()
        else if (requestCode == 21) status.text = "إذن الإشعارات مطلوب لاستمرار الجلسة خارج الشاشة."
    }

    private fun begin(askAgain: Boolean = true) {
        if (app == null || active || starting || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            if (askAgain) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 21)
            else status.text = "إذن الإشعارات مطلوب لاستمرار الجلسة خارج الشاشة."
            return
        }
        if (!LiveVoiceService.canNotify(this)) { status.text = "فعّل إشعارات Eagle لإبقاء الصوت آمناً خارج الشاشة."; return }
        if (org.ecangi.agent.iaaa.screen.ScreenPolicy.stopped.get()) {
            AlertDialog.Builder(this).setMessage("هل تريد إعادة تفعيل خدمة Eagle؟")
                .setPositiveButton("تفعيل") { _, _ -> org.ecangi.agent.iaaa.screen.ScreenPolicy.resume(byOwner = true); begin() }
                .setNegativeButton("إلغاء", null).show()
            return
        }
        val language = if (languagePicker.selectedItemPosition == 1) VoiceProfile.Language.MSA else VoiceProfile.Language.LEBANESE
        starting = true; refresh()
        status.text = "اتصال…"
        try { LiveVoiceService.start(this, language, VoiceProfile.bufferMs(bufferPicker.selectedItemPosition), VoiceProfile.voice(voicePicker.selectedItemPosition)) }
        catch (e: Exception) { starting = false; refresh(); status.text = "تعذّر بدء الخدمة: ${e.javaClass.simpleName}" }
        scope.launch { delay(5000); starting = false; refresh() }
    }

    private fun halt() { starting = false; LiveVoiceService.stop(this); refresh() }

    override fun onResume() {
        super.onResume()
        observing = scope.launch {
            launch { LiveVoiceService.state.collect { s ->
                starting = false
                // The screen always shows the true session state, including after the app was reopened.
                status.text = s.status.ifBlank { if (s.active) "الجلسة الصوتية تعمل." else "الجلسة الصوتية متوقفة." }
                metrics.text = s.metrics; transcript.text = s.transcript
                refresh()
            } }
            launch { LiveVoiceService.approvals.pending.collectLatest { pending ->
                if (pending == null) return@collectLatest
                val dialog = AlertDialog.Builder(this@MainActivity).setTitle(pending.title).setMessage(pending.message)
                    .setPositiveButton(pending.positive) { _, _ -> LiveVoiceService.approvals.decide(pending.id, true) }
                    .setNegativeButton("رفض") { _, _ -> LiveVoiceService.approvals.decide(pending.id, false) }
                    .setOnCancelListener { LiveVoiceService.approvals.decide(pending.id, false) }.create()
                dialog.show()
                try { awaitCancellation() } finally { dialog.dismiss() }
            } }
        }
    }
    override fun onPause() { observing?.cancel(); observing = null; super.onPause() }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
