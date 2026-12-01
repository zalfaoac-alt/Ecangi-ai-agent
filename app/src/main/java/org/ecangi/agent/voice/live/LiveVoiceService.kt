package org.ecangi.agent.voice.live

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.FirebaseAI
import com.google.firebase.ai.type.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.ecangi.agent.cleanv2.VoiceAudioLease
import org.ecangi.agent.cleanv2.VoiceSettings
import org.ecangi.agent.iaaa.screen.EagleAccessibilityService
import org.ecangi.agent.iaaa.screen.ScreenPolicy

/** One foreground microphone owner; the activity is only a view of the session. */
@OptIn(PublicPreviewAPI::class)
class LiveVoiceService : Service() {
    companion object {
        private const val CHANNEL = "eagle_live_voice"
        private const val ID = 7103
        private const val START = "org.ecangi.agent.voice.START"
        private const val STOP = "org.ecangi.agent.voice.STOP"
        private val mutableState = MutableStateFlow(LiveSessionState())
        internal val state = mutableState.asStateFlow()
        internal val approvals = LiveApprovalQueue()
        internal fun start(context: Context, language: VoiceProfile.Language, buffer: Int, voice: String?) {
            context.startForegroundService(Intent(context, LiveVoiceService::class.java).setAction(START)
                .putExtra("language", language.name).putExtra("buffer", buffer).putExtra("voice", voice))
        }
        fun stop(context: Context) {
            context.stopService(Intent(context, LiveVoiceService::class.java))
        }
        fun canNotify(context: Context): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Eagle — المحادثة الصوتية", NotificationManager.IMPORTANCE_LOW))
            return manager.areNotificationsEnabled() &&
                manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var foregroundStarted = false
    private val stopListener: (Boolean) -> Unit = { stopped -> if (stopped) scope.launch { halt() } }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onCreate() {
        super.onCreate()
        ScreenPolicy.attach(this)
        ScreenPolicy.addStopListener(stopListener)
        scope.launch { approvals.pending.collect {
            android.util.Log.i("EagleLive", if (it == null) "APPROVAL_CLEAR" else "APPROVAL_PENDING")
            if (foregroundStarted) publishNotification()
        } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) { halt(); return START_NOT_STICKY }
        if (intent?.action != START || job != null) return START_NOT_STICKY
        if (ScreenPolicy.stopped.get() || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ||
            !canNotify(this)) {
            mutableState.value = LiveSessionState(status = "يلزم تفعيل Eagle والميكروفون والإشعارات أولاً.")
            stopSelf()
            return START_NOT_STICKY
        }
        val configured = FirebaseApp.getApps(this).firstOrNull { it.name == FirebaseApp.DEFAULT_APP_NAME }
        if (configured == null) { mutableState.value = LiveSessionState(status = "استورد إعداد Firebase أولاً."); stopSelf(); return START_NOT_STICKY }
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            else startForeground(ID, notification())
            foregroundStarted = true
        } catch (_: Exception) {
            mutableState.value = LiveSessionState(status = "تعذّر بدء خدمة الميكروفون. افتح Eagle وابدأ من الشاشة.")
            stopSelf(); return START_NOT_STICKY
        }
        if (!VoiceAudioLease.acquire(this)) {
            mutableState.value = LiveSessionState(status = "الميكروفون مشغول بجلسة أخرى.")
            stopSelf(); return START_NOT_STICKY
        }
        mutableState.value = LiveSessionState(active = true, status = "اتصال…")
        val language = runCatching { VoiceProfile.Language.valueOf(intent.getStringExtra("language").orEmpty()) }.getOrDefault(VoiceProfile.Language.MSA)
        val buffer = intent.getIntExtra("buffer", 1500)
        val voice = intent.getStringExtra("voice")
        val work = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val ready = CompletableDeferred<Unit>()
                VoiceAudioLease.whenReady(this@LiveVoiceService) { ready.complete(Unit) }
                withTimeout(5000) { ready.await() }
                EagleAccessibilityService.instance?.refreshOwnerControls()
                var failures = 0
                while (isActive && !ScreenPolicy.stopped.get()) {
                    val duration = runSession(configured, language, buffer, voice)
                    ensureActive()
                    failures = LiveRetryPolicy.failures(failures, duration)
                    val wait = LiveRetryPolicy.delayMs(failures, !ScreenPolicy.stopped.get() &&
                        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
                        canNotify(this@LiveVoiceService)) ?: break
                    mutableState.value = mutableState.value.copy(status = "إعادة الاتصال بالصوت تلقائياً…", transcript = "")
                    delay(wait)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { mutableState.value = LiveSessionState(status = "تعذّر بدء الجلسة.") }
            finally {
                approvals.cancel()
                VoiceAudioLease.release(this@LiveVoiceService)
                job = null
                mutableState.value = mutableState.value.copy(active = false, transcript = "")
                stopSelf()
            }
        }
        job = work
        work.start()
        return START_NOT_STICKY
    }

    private suspend fun runSession(configured: FirebaseApp, language: VoiceProfile.Language, bufferMs: Int, voiceName: String?): Long = coroutineScope {
        var session: LiveSession? = null
        val started = SystemClock.elapsedRealtime()
        var audioStarted = -1L
        val speech = LiveRoutineOpen()
        val attemptJob = SupervisorJob(currentCoroutineContext()[Job])
        try {
            val ownerUi = LiveEagleOwnerUi(applicationContext, { mutableState.value.active && attemptJob.isActive }, attemptJob,
                if (language == VoiceProfile.Language.MSA) VoiceSettings.Language.ARABIC else VoiceSettings.Language.LEBANESE,
                approvals::request, speech)
            val model = FirebaseAI.getInstance(configured).liveModel(
                modelName = "gemini-3.1-flash-live-preview", tools = EagleLiveBridge.tools(),
                systemInstruction = content { text(VoiceProfile.instruction(language, voiceName) + "\n" + EagleLiveBridge.instruction) },
                generationConfig = liveGenerationConfig {
                    responseModality = ResponseModality.AUDIO
                    if (voiceName != null) speechConfig = SpeechConfig(voice = Voice(voiceName))
                    inputAudioTranscription = AudioTranscriptionConfig()
                    outputAudioTranscription = AudioTranscriptionConfig()
                }
            )
            session = withTimeout(25_000) { model.connect() }
            val activeSession = session
            val connectedMs = SystemClock.elapsedRealtime() - started
            var firstInput = -1L; var firstOutput = -1L
            var input = ""; var output = ""
            mutableState.value = LiveSessionState(true, "جلسة صوتية — تحدّث بالعربية",
                "اتصال: ${connectedMs}ms | مخزن مطلوب: ${bufferMs}ms")
            val onTranscript: (Transcription?, Transcription?) -> Unit = { incoming, outgoing ->
                if (outgoing?.text?.isNotBlank() == true) speech.output()
                incoming?.text?.let { speech.input(it, SystemClock.elapsedRealtime()) }
                scope.launch {
                    if (!mutableState.value.active || !attemptJob.isActive) return@launch
                    val now = SystemClock.elapsedRealtime() - started
                    incoming?.text?.let { if (firstInput < 0) firstInput = now; input = (input + it).takeLast(500) }
                    outgoing?.text?.let { if (firstOutput < 0) firstOutput = now; output = (output + it).takeLast(500) }
                    mutableState.value = mutableState.value.copy(metrics =
                        "اتصال: ${connectedMs}ms | مخزن: ${bufferMs}ms | أول وارد: ${firstInput}ms | أول صادر: ${firstOutput}ms",
                        transcript = "أنت: $input\nEagle: $output")
                }
            }
            if (bufferMs == 0) {
                activeSession.startAudioConversation(functionCallHandler = ownerUi::handle, transcriptHandler = onTranscript, enableInterruptions = false)
            } else {
                val minimum = AudioTrack.getMinBufferSize(24000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
                require(minimum > 0) { "Unsupported PCM playback format" }
                val audioConfig = LiveAudioConversationConfig.Builder().setEnableInterruptions(false)
                    .setFunctionCallHandler(ownerUi::handle).setTranscriptHandler(onTranscript)
                    .setInitializationHandler { _, playback -> playback.setBufferSizeInBytes(VoiceProfile.playbackBytes(bufferMs, minimum)) }
                    .build()
                activeSession.startAudioConversation(audioConfig)
            }
            audioStarted = SystemClock.elapsedRealtime()
            android.util.Log.i("EagleLive", "AUDIO_CONVERSATION_STARTED")
            while (currentCoroutineContext().isActive && !activeSession.isClosed() && activeSession.isAudioConversationActive()) delay(250)
            android.util.Log.i("EagleLive", "AUDIO_CONVERSATION_ENDED")
            mutableState.value = mutableState.value.copy(status = "انتهت الجلسة الصوتية من المحرك. يمكنك البدء مجدداً.")
        } catch (_: TimeoutCancellationException) {
            mutableState.value = mutableState.value.copy(status = "انتهت مهلة الاتصال. تحقق من الشبكة وApp Check.")
        } catch (e: CancellationException) {
            mutableState.value = mutableState.value.copy(status = "متوقف.")
            throw e
        } catch (e: Exception) {
            mutableState.value = mutableState.value.copy(status = "تعذّر الاتصال أو الصوت: ${e.javaClass.simpleName}.")
        } finally {
            attemptJob.cancel()
            approvals.cancel()
            withContext(NonCancellable) {
                attemptJob.join()
                session?.stopAudioConversation()
                session?.close()
            }
        }
        if (audioStarted < 0) 0L else SystemClock.elapsedRealtime() - audioStarted
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(this, ID, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, ID + 1, Intent(this, LiveVoiceService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val pending = approvals.pending.value != null
        return Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Eagle AI — الصوت")
            .setContentText(if (pending) "طلب موافقة — اضغط لفتح Eagle" else "جلسة صوتية نشطة — اضغط للعودة")
            .setContentIntent(open).addAction(Notification.Action.Builder(null, "إيقاف", stop).build())
            .setOngoing(true).setVisibility(Notification.VISIBILITY_PRIVATE).build()
    }

    private fun publishNotification() {
        if (foregroundStarted) runCatching { getSystemService(NotificationManager::class.java).notify(ID, notification()) }
    }
    private fun halt() {
        approvals.cancel()
        if (job == null) stopSelf() else job?.cancel()
    }
    override fun onTaskRemoved(rootIntent: Intent?) { halt(); super.onTaskRemoved(rootIntent) }
    override fun onDestroy() {
        ScreenPolicy.removeStopListener(stopListener)
        approvals.cancel(); scope.cancel()
        if (job == null) VoiceAudioLease.release(this)
        if (foregroundStarted) stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
