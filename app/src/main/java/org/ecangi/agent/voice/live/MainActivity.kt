package org.ecangi.agent.voice.live

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import android.widget.Button
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.media.AudioTrack
import android.media.AudioFormat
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
    @Volatile private var foreground = false
    private val stopListener: (Boolean) -> Unit = { if (it) runOnUiThread { halt() } }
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
        org.ecangi.agent.iaaa.screen.ScreenPolicy.addStopListener(stopListener)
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
        ), 3)
        status = label("استورد ملف إعدادات Firebase.")
        configUi = LiveConfigUi(this, status, ::importRaw)
        importButton = button("اختيار google-services.json") { configUi.chooseFile(false) }
        alternativeButton = button("اختيار من مدير الملفات — بديل") { configUi.chooseFile(true) }
        pasteButton = button("لصق محتوى ملف JSON — بديل") { configUi.pasteConfig() }
        tokenButton = button("رمز App Check الخاص بالاختبار") { configUi.showDebugToken(app) }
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

    @Deprecated("Used for a small standalone test Activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        configUi.onActivityResult(requestCode, resultCode, data)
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
                val ownerUi = LiveEagleOwnerUi(this@MainActivity, { foreground }, coroutineContext[Job]!!,
                    if (language == VoiceProfile.Language.MSA) org.ecangi.agent.cleanv2.VoiceSettings.Language.ARABIC else org.ecangi.agent.cleanv2.VoiceSettings.Language.LEBANESE)
                val model = FirebaseAI.getInstance(configured).liveModel(
                    modelName = modelName,
                    tools = EagleLiveBridge.tools(),
                    systemInstruction = content { text(VoiceProfile.instruction(language, voiceName) + "\n" + EagleLiveBridge.instruction) },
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
                    activeSession.startAudioConversation(functionCallHandler = ownerUi::handle, transcriptHandler = onTranscript, enableInterruptions = false)
                } else {
                    val minimum = AudioTrack.getMinBufferSize(24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
                    require(minimum > 0) { "Unsupported PCM playback format" }
                    val bufferBytes = VoiceProfile.playbackBytes(bufferMs, minimum)
                    val audioConfig = LiveAudioConversationConfig.Builder()
                        .setEnableInterruptions(false)
                        .setFunctionCallHandler(ownerUi::handle)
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

    override fun onResume() { super.onResume(); foreground = true }
    override fun onPause() { foreground = false; super.onPause() }
    override fun onStop() { halt(); super.onStop() }
    override fun onDestroy() { org.ecangi.agent.iaaa.screen.ScreenPolicy.removeStopListener(stopListener); scope.cancel(); super.onDestroy() }
}
