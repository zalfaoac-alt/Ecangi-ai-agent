package org.ecangi.agent.voice.live

import android.Manifest
import android.app.AlertDialog
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import android.widget.Button
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.Toast
import android.util.AtomicFile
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
import org.ecangi.agent.cleanv2.components.approvalLine
import org.ecangi.agent.iaaa.execution.ExecutionTasks
import org.ecangi.agent.iaaa.execution.TaskMachine
import org.ecangi.agent.iaaa.execution.TaskRunner
import org.ecangi.agent.iaaa.execution.ExecutionPolicy
import java.io.File

@OptIn(PublicPreviewAPI::class)
class MainActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observing: Job? = null
    private var taskLine = ""
    private var shownTaskId: String? = null
    private var starting = false
    private val active get() = LiveVoiceService.state.value.active
    private var app: FirebaseApp? = null
    private lateinit var status: TextView
    private lateinit var configUi: LiveConfigUi
    private lateinit var taskPanel: LiveTaskPanel
    private lateinit var avatar: VoiceAvatarHeader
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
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
        label("الصوت يرسل إلى Google. كل طلب صوتي ينتقل إلى نواة Eagle؛ الإجراءات الحساسة تبقى خاضعة لصلاحياتها وموافقاتك.")
        avatar = VoiceAvatarHeader(this, column)
        taskPanel = LiveTaskPanel(this, column)
        fun picker(options: List<String>, selected: Int): Spinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, options)
            setSelection(selected)
            column.addView(this)
        }
        label("لغة المحادثة")
        languagePicker = picker(listOf("لبنانية عامة — تجريبية", "العربية الفصحى"), 0)
        label("الصوت")
        voicePicker = picker(listOf("Sulafat — أنثوي دافئ", "Vindemiatrix — أنثوي لطيف", "صوت Google الأصلي", "Charon — ذكوري واضح"), VoiceAvatarSettings.voiceIndex(this))
        avatar.bindVoicePicker(voicePicker)
        label("تشغيل الصوت")
        bufferPicker = picker(listOf(
            "إعداد Google الأصلي", "استقرار — 500ms", "شبكة ضعيفة — 1000ms",
            "شبكة ضعيفة جداً — 1500ms", "استقرار إضافي — 2000ms", "أقصى استقرار تجريبي — 3000ms"
        ), 3)
        status = label("استورد ملف إعدادات Firebase.")
        configUi = LiveConfigUi(this, status, ::importRaw)
        importButton = button("اختيار google-services.json") { configUi.chooseFile(false) }
        alternativeButton = button("اختيار من مدير الملفات — بديل") { configUi.chooseFile(true) }
        pasteButton = button("لصق محتوى ملف JSON — بديل") { configUi.pasteConfig() }
        tokenButton = button("رمز App Check الخاص بالاختبار") { configUi.showDebugToken(app) }
        start = button("بدء المحادثة الصوتية") { startFromOwner() }
        stop = button("إيقاف الميكروفون والمحادثة") { halt() }
        metrics = label("القياسات: —")
        transcript = label("النص المؤقت: —")
        setContentView(ScrollView(this).apply { addView(column) })
        if (configFile.exists()) {
            try { configure(LabConfig.parse(configFile.readText())) }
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
                    val file = AtomicFile(configFile)
                    val stream = file.startWrite()
                    try { stream.write(raw.toByteArray(Charsets.UTF_8)); file.finishWrite(stream) }
                    catch (e: Exception) { file.failWrite(stream); throw e }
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
        if (requestCode == 20 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) begin()
        else if (requestCode == 20) status.text = "إذن الميكروفون مطلوب."
        else if (requestCode == 21 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) begin()
        else if (requestCode == 21) status.text = "إذن الإشعارات مطلوب لاستمرار الجلسة خارج الشاشة."
    }

    private fun startFromOwner() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) begin()
        else requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 20)
    }

    private fun consumeStartIntent() {
        if (!intent.getBooleanExtra("eagle_live_start", false)) return
        intent.removeExtra("eagle_live_start")
        if (app != null && !active && !starting) startFromOwner()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent); setIntent(intent)
        if (hasWindowFocus()) consumeStartIntent()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) consumeStartIntent()
    }

    private fun begin() {
        if (app == null || active || starting || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 21); return
        }
        if (!LiveVoiceService.canNotify(this)) { status.text = "فعّل إشعارات Eagle لإبقاء الصوت آمناً خارج الشاشة."; return }
        val power = getSystemService(android.os.PowerManager::class.java)
        val prefs = getSharedPreferences("eagle_live_prefs", MODE_PRIVATE)
        val ignoring = power?.isIgnoringBatteryOptimizations(packageName) ?: true
        if (BatteryExemption.shouldAsk(ignoring, prefs.getBoolean("battery_asked", false))) {
            prefs.edit().putBoolean("battery_asked", true).apply()
            runCatching {
                startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    android.net.Uri.parse("package:" + packageName)))
            }
            status.text = "امنح Eagle الاستمرار في الخلفية من نافذة البطارية، ثم اضغط ابدأ مرة أخرى."
            return
        }
        if (org.ecangi.agent.iaaa.screen.ScreenPolicy.stopped.get()) {
            AlertDialog.Builder(this).setMessage("هل تريد إعادة تفعيل خدمة Eagle؟")
                .setPositiveButton("تفعيل") { _, _ -> org.ecangi.agent.iaaa.screen.ScreenPolicy.resume(byOwner = true); begin() }
                .setNegativeButton("إلغاء", null).show()
            return
        }
        starting = true; refresh()
        val consent = AlertDialog.Builder(this).setTitle("جلسة Eagle الصوتية")
            .setMessage("Gemini يستقبل الصوت. إذا اخترت النطق المباشر، سترسل إلى Google إجابات Eagle التي طلبتها، وقد تتضمن معلومات شخصية. لا ترسل ملفات أو سجلات الأدوات الخام تلقائياً. الإجراءات الحساسة تبقى خاضعة للموافقة.")
            .setPositiveButton("بدء ونطق النتائج") { _, _ -> startSession(true) }
            .setNeutralButton("طلب الموافقة على النتائج") { _, _ -> startSession(false) }
            .setNegativeButton("إلغاء") { _, _ -> starting = false; refresh() }
            .setOnCancelListener { starting = false; refresh() }.create()
        consent.show()
    }
    private fun startSession(shareAnswers: Boolean) {
        val language = if (languagePicker.selectedItemPosition == 1) VoiceProfile.Language.MSA else VoiceProfile.Language.LEBANESE
        status.text = "اتصال…"
        try { LiveVoiceService.start(this, language, VoiceProfile.bufferMs(bufferPicker.selectedItemPosition), VoiceProfile.voice(voicePicker.selectedItemPosition), shareAnswers) }
        catch (e: Exception) { starting = false; refresh(); status.text = "تعذّر بدء الخدمة: ${e.javaClass.simpleName}" }
        scope.launch { delay(5000); starting = false; refresh() }
    }

    private fun halt() { starting = false; LiveVoiceService.stop(this); refresh() }

    override fun onResume() {
        super.onResume()
        org.ecangi.agent.iaaa.execution.AppPresence.onScreen.set(true)
        org.ecangi.agent.iaaa.screen.EagleAccessibilityService.instance?.refreshOwnerControls()
        observing = scope.launch {
            launch { avatar.observe() }
            launch { LiveVoiceService.taskRows.collect { taskPanel.render(it) } }
            launch { LiveVoiceService.state.collect { s ->
                if (s.active || s.status.isNotBlank()) {
                    starting = false
                    status.text = listOf("الحالة: " + VoiceIndicator.label(s.active, s.taskSummary, s.status.contains("موافقة")), s.status, s.taskSummary, taskLine).filter { it.isNotBlank() }.joinToString("\n"); metrics.text = s.metrics; transcript.text = s.transcript
                    refresh()
                }
            } }
            launch { while (isActive) {
                val tasks = withContext(Dispatchers.IO) { runCatching { ExecutionTasks.store(this@MainActivity).all() }.getOrDefault(emptyList()) }
                taskLine = tasks.filter { it.state == TaskMachine.State.RUNNING || it.state == TaskMachine.State.QUEUED }
                    .joinToString("\n") { "مهمة قيد التنفيذ: " + it.goal.take(60) }
                val waiting = tasks.firstOrNull { it.state == TaskMachine.State.WAITING_FOR_APPROVAL }
                val key = waiting?.let { it.id + ":" + it.next }
                if (waiting != null && key != shownTaskId) {
                    shownTaskId = key
                    val dialog = AlertDialog.Builder(this@MainActivity).setTitle("موافقة على خطوة من مهمة")
                        .setMessage(approvalLine(waiting))
                        .setPositiveButton("موافقة") { _, _ -> scope.launch { withContext(Dispatchers.IO) {
                            val store = ExecutionTasks.store(this@MainActivity)
                            val step = waiting.current
                            if (step != null && TaskRunner.approve(store, waiting.id, System.currentTimeMillis(), step.id, ExecutionPolicy.stepHash(step)))
                                ExecutionTasks.runWhileHeIsHere(this@MainActivity, waiting.id) { org.ecangi.agent.iaaa.execution.AppPresence.here(LiveVoiceService.state.value.active) }
                        } } }
                        .setNegativeButton("رفض") { _, _ -> scope.launch { withContext(Dispatchers.IO) {
                            ExecutionTasks.store(this@MainActivity).apply(waiting.id, TaskMachine.Event.DENIED, "refused by the owner")
                        } } }.create()
                    dialog.show(); dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
                delay(3000)
            } }
            launch { LiveVoiceService.approvals.pending.collectLatest { pending ->
                if (pending == null) return@collectLatest
                val dialog = AlertDialog.Builder(this@MainActivity).setTitle(pending.title).setMessage(pending.message)
                    .setPositiveButton(pending.positive) { _, _ -> LiveVoiceService.approvals.decide(pending.id, true) }
                    .setNegativeButton("رفض") { _, _ -> LiveVoiceService.approvals.decide(pending.id, false) }
                    .setOnCancelListener { LiveVoiceService.approvals.decide(pending.id, false) }.create()
                dialog.show(); dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                try { awaitCancellation() } finally { dialog.dismiss() }
            } }
        }
    }
    override fun onPause() { observing?.cancel(); observing = null; taskPanel.render(emptyList()); org.ecangi.agent.iaaa.execution.AppPresence.onScreen.set(false); super.onPause() }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
