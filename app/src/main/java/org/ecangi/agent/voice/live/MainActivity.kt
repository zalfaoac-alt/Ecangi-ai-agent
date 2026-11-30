package org.ecangi.agent.voice.live

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.os.SystemClock
import android.view.WindowManager
import android.widget.Button
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.media.AudioTrack
import android.media.AudioFormat
import android.widget.EditText
import android.widget.Toast
import android.util.AtomicFile
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.ai.FirebaseAI
import com.google.firebase.ai.type.*
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import kotlinx.coroutines.*
import java.io.File

@OptIn(PublicPreviewAPI::class)
class MainActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var conversation: Job? = null
    private var app: FirebaseApp? = null
    private lateinit var status: TextView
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
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (20 * resources.displayMetrics.density).toInt()
            setPadding(p, p, p, p)
        }
        fun label(value: String, size: Float = 16f): TextView =
            TextView(this).apply { text = value; textSize = size; column.addView(this) }
        fun button(value: String, action: () -> Unit): Button =
            Button(this).apply { text = value; setOnClickListener { action() }; column.addView(this) }
        label("Eagle Voice Lab — v0.4", 24f)
        label("نسخة اختبار مستقلة — الصوت يرسل إلى Google. لا تستخدم بيانات شخصية أو سرية.")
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
        ), 3)
        status = label("استورد ملف إعدادات Firebase.")
        importButton = button("اختيار google-services.json") { chooseFile(false) }
        alternativeButton = button("اختيار من مدير الملفات — بديل") { chooseFile(true) }
        pasteButton = button("لصق محتوى ملف JSON — بديل") { pasteConfig() }
        tokenButton = button("رمز App Check الخاص بالاختبار") { showDebugToken() }
        start = button("بدء المحادثة الصوتية") {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) begin()
            else requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 20)
        }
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

    private fun chooseFile(alternative: Boolean) {
        status.text = "اختر ملف google-services.json من Downloads."
        Toast.makeText(this, "فتح مدير الملفات…", Toast.LENGTH_SHORT).show()
        try {
            val intent = Intent(if (alternative) Intent.ACTION_GET_CONTENT else Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivityForResult(if (alternative) Intent.createChooser(intent, "اختر ملف الإعدادات") else intent, 10)
        } catch (e: Exception) {
            status.text = "E01: تعذر فتح مدير الملفات (${e.javaClass.simpleName}). جرّب الزر البديل أو اللصق."
        }
    }

    private fun pasteConfig() {
        val input = EditText(this).apply {
            hint = "محتوى JSON بالكامل"
            minLines = 4
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        val dialog = AlertDialog.Builder(this).setTitle("استيراد خاص")
            .setMessage("افتح ملف الإعدادات في محرر نصوص وانسخ محتواه بالكامل. لا ترسله إلى أي شخص.")
            .setView(input).setPositiveButton("استيراد") { _, _ ->
                val raw = input.text.toString()
                input.text.clear()
                importRaw { raw }
            }
            .setNegativeButton("إلغاء") { _, _ -> input.text.clear() }.create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.show()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }

    @Deprecated("Used for a small standalone test Activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 10) return
        if (resultCode != RESULT_OK) {
            status.text = "E02: لم يُستلم ملف (أُلغي الاختيار). جرّب مدير الملفات البديل."
            return
        }
        val uri = data?.data
        if (uri == null) {
            status.text = "E02: مدير الملفات لم يرسل مسار الملف. جرّب الطريقة البديلة."
            return
        }
        importRaw {
            contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                val buffer = CharArray(4096)
                val out = StringBuilder()
                while (true) {
                    val n = reader.read(buffer)
                    if (n < 0) break
                    out.append(buffer, 0, n)
                    require(out.length <= 65536)
                }
                out.toString()
            } ?: error("File unavailable")
        }
    }

    private fun importRaw(read: () -> String) {
        if (importing || conversation != null) return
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
        val busy = conversation != null || importing
        start.isEnabled = app != null && !busy
        stop.isEnabled = conversation != null
        tokenButton.isEnabled = app != null && !busy
        importButton.isEnabled = !busy
        alternativeButton.isEnabled = !busy
        pasteButton.isEnabled = !busy
        languagePicker.isEnabled = !busy
        bufferPicker.isEnabled = !busy
        voicePicker.isEnabled = !busy
    }

    private fun showDebugToken() {
        val configured = app ?: return
        // Debug SDK stores its generated token in private preferences. This lab-only
        // compatibility path is not a public SDK contract; ADB Logcat is the fallback.
        status.text = "جارٍ تجهيز رمز الاختبار…"
        FirebaseAppCheck.getInstance(configured).getAppCheckToken(false).addOnCompleteListener {
            if (isFinishing || isDestroyed) return@addOnCompleteListener
            val token = getSharedPreferences(
                "com.google.firebase.appcheck.debug.store.${configured.persistenceKey}",
                Context.MODE_PRIVATE
            ).getString("com.google.firebase.appcheck.debug.DEBUG_SECRET", null)
            if (token.isNullOrBlank()) {
                status.text = "لم يظهر الرمز. استخدم Logcat المحلي أو أعد المحاولة."
                return@addOnCompleteListener
            }
            status.text = if (it.isSuccessful) "تم التحقق من App Check." else "سجّل الرمز في Firebase ثم أعد المحاولة."
            val dialog = AlertDialog.Builder(this).setTitle("رمز اختبار سري")
                .setMessage("انسخ الرمز إلى Firebase فقط. لا ترسله أو تنشره.")
                .setPositiveButton("نسخ الرمز") { _, _ ->
                    val clip = ClipData.newPlainText("App Check debug", token)
                    if (Build.VERSION.SDK_INT >= 33) {
                        clip.description.extras = PersistableBundle().apply {
                            putBoolean("android.content.extra.IS_SENSITIVE", true)
                        }
                    }
                    getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                }
                .setNegativeButton("إغلاق", null).create()
            dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            dialog.show()
            dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 20 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) begin()
        else if (requestCode == 20) status.text = "إذن الميكروفون مطلوب."
    }

    @SuppressLint("MissingPermission")
    private fun begin() {
        val configured = app ?: return
        if (conversation != null || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        status.text = "اتصال…"
        transcript.text = "النص المؤقت: —"
        metrics.text = "القياسات: —"
        val language = if (languagePicker.selectedItemPosition == 1) VoiceProfile.Language.MSA else VoiceProfile.Language.LEBANESE
        val bufferMs = VoiceProfile.bufferMs(bufferPicker.selectedItemPosition)
        val voiceName = VoiceProfile.voice(voicePicker.selectedItemPosition)
        val started = SystemClock.elapsedRealtime()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var session: LiveSession? = null
            var failure = false
            try {
                val model = FirebaseAI.getInstance(configured).liveModel(
                    modelName = modelName,
                    systemInstruction = content { text(VoiceProfile.instruction(language, voiceName)) },
                    generationConfig = liveGenerationConfig {
                        responseModality = ResponseModality.AUDIO
                        if (voiceName != null) speechConfig = SpeechConfig(voice = Voice(voiceName))
                        inputAudioTranscription = AudioTranscriptionConfig()
                        outputAudioTranscription = AudioTranscriptionConfig()
                    }
                )
                session = withTimeout(25_000) { model.connect() }
                val connectedMs = SystemClock.elapsedRealtime() - started
                metrics.text = "اتصال: ${connectedMs} ms | مخزن التشغيل المطلوب: ${bufferMs} ms (0 = Google)"
                val activeSession = session
                var firstInput = -1L
                var firstOutput = -1L
                var input = ""
                var output = ""
                status.text = "جلسة صوتية — تحدّث بالعربية"
                val onTranscript: (Transcription?, Transcription?) -> Unit = { incoming, outgoing ->
                        runOnUiThread {
                            if (conversation?.isActive != true) return@runOnUiThread
                            val now = SystemClock.elapsedRealtime() - started
                            incoming?.text?.let {
                                if (firstInput < 0) firstInput = now
                                input = (input + it).takeLast(500)
                            }
                            outgoing?.text?.let {
                                if (firstOutput < 0) firstOutput = now
                                output = (output + it).takeLast(500)
                            }
                            metrics.text = "اتصال: ${connectedMs}ms | مخزن مطلوب: ${bufferMs}ms | أول نص وارد: ${firstInput}ms | أول نص صادر: ${firstOutput}ms"
                            transcript.text = "أنت: $input\nEagle: $output"
                        }
                    }
                if (bufferMs == 0) {
                    // Preserve the working v0.2 SDK path for A/B comparison.
                    activeSession.startAudioConversation(transcriptHandler = onTranscript, enableInterruptions = false)
                } else {
                    val minimum = AudioTrack.getMinBufferSize(24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
                    require(minimum > 0) { "Unsupported PCM playback format" }
                    val bufferBytes = VoiceProfile.playbackBytes(bufferMs, minimum)
                    val audioConfig = LiveAudioConversationConfig.Builder()
                        .setEnableInterruptions(false)
                        .setTranscriptHandler(onTranscript)
                        .setInitializationHandler { _, playback -> playback.setBufferSizeInBytes(bufferBytes) }
                        .build()
                    activeSession.startAudioConversation(audioConfig)
                }
                while (isActive && activeSession.isAudioConversationActive()) delay(250)
                status.text = "انتهت الجلسة. يمكنك البدء مجدداً."
            } catch (e: TimeoutCancellationException) {
                failure = true
                status.text = "انتهت مهلة الاتصال. تحقق من الإنترنت وApp Check."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = true
                status.text = "تعذّر الاتصال أو الصوت: ${e.javaClass.simpleName}. تحقق من App Check والحصة والشبكة."
            } finally {
                withContext(NonCancellable) {
                    try { session?.close() } catch (_: Exception) {}
                    if (!failure && status.text.toString().startsWith("إيقاف")) status.text = "متوقف."
                    conversation = null
                    transcript.text = "النص المؤقت: —"
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    refresh()
                }
            }
        }
        conversation = job
        refresh()
        job.start()
    }

    private fun halt() {
        if (conversation != null) {
            status.text = "إيقاف الجلسة…"
            conversation?.cancel()
        }
    }

    override fun onStop() { halt(); super.onStop() }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
