package org.ecangi.agent.voice.live

import android.Manifest
import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.FirebaseAI
import com.google.firebase.ai.type.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.cleanv2.VoiceAudioLease
import org.ecangi.agent.cleanv2.VoiceSettings
import org.ecangi.agent.iaaa.screen.EagleAccessibilityService
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import java.util.UUID

/** One foreground microphone owner; the activity is only a view of the session. */
@OptIn(PublicPreviewAPI::class)
class LiveVoiceService : Service() {
    companion object {
        private const val CHANNEL = "eagle_live_voice"
        private const val ID = 7103
        private const val APPROVAL_CHANNEL = "eagle_live_approval_requests_v1"
        private const val APPROVAL_NOTICE_ID = 73103
        private const val START = "org.ecangi.agent.voice.START"
        private const val STOP = "org.ecangi.agent.voice.STOP"
        private const val APPROVE = "org.ecangi.agent.voice.APPROVE"
        private const val REJECT = "org.ecangi.agent.voice.REJECT"
        private const val APPROVAL_SCHEME = "eagle-live-approval"
        private const val APPROVAL_ID = "approvalId"
        private val mutableState = MutableStateFlow(LiveSessionState())
        internal val state = mutableState.asStateFlow()
        internal val approvals = LiveApprovalQueue()
        internal fun start(context: Context, language: VoiceProfile.Language, buffer: Int, voice: String?, shareAnswers: Boolean) {
            context.startForegroundService(Intent(context, LiveVoiceService::class.java).setAction(START)
                .putExtra("language", language.name).putExtra("buffer", buffer).putExtra("voice", voice)
                .putExtra("share_answers", shareAnswers))
        }
        fun stop(context: Context) {
            context.stopService(Intent(context, LiveVoiceService::class.java))
        }
        /** Opens the secure request review, never starts or approves a session. */
        internal fun reviewIntent(context: Context): Intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

        fun canNotify(context: Context): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Eagle — المحادثة الصوتية", NotificationManager.IMPORTANCE_LOW))
            manager.createNotificationChannel(NotificationChannel(APPROVAL_CHANNEL, "Eagle — طلبات الموافقة", NotificationManager.IMPORTANCE_HIGH))
            return manager.areNotificationsEnabled() &&
                manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var foregroundStarted = false
    private val approvalSession = UUID.randomUUID().toString()
    private val approvalReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!foregroundStarted || ScreenPolicy.stopped.get()) return
            val allowed = when (intent.action) {
                APPROVE -> true
                REJECT -> false
                else -> return
            }
            val id = intent.getLongExtra(APPROVAL_ID, 0)
            if (id > 0 && intent.data == approvalUri(id)) approvals.decide(id, allowed)
        }
    }
    private val stopListener: (Boolean) -> Unit = { stopped -> if (stopped) scope.launch { halt() } }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onCreate() {
        super.onCreate()
        ScreenPolicy.attach(this)
        ScreenPolicy.addStopListener(stopListener)
        val approvalFilter = IntentFilter().apply {
            addAction(APPROVE)
            addAction(REJECT)
            addDataScheme(APPROVAL_SCHEME)
        }
        ContextCompat.registerReceiver(this, approvalReceiver, approvalFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
        scope.launch { state.map { it.status to it.taskSummary }.distinctUntilChanged().collect { if (foregroundStarted) publishNotification() } }
        scope.launch { approvals.pending.collect {
            android.util.Log.i("EagleLive", if (it == null) "APPROVAL_CLEAR" else "APPROVAL_PENDING")
            if (foregroundStarted) {
                publishNotification()
                publishApprovalNotice(it)
            }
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
        val shareAnswers = intent.getBooleanExtra("share_answers", false)
        val history = mutableListOf<ChatMessage>()
        val work = scope.launch(start = CoroutineStart.LAZY) {
            val tasks = LiveTaskBroker(this)
            val taskStatus = launch { tasks.summary.collect { summary -> mutableState.update { it.copy(taskSummary = summary) } } }
            try {
                val ready = CompletableDeferred<Unit>()
                VoiceAudioLease.whenReady(this@LiveVoiceService) { ready.complete(Unit) }
                withTimeout(5000) { ready.await() }
                EagleAccessibilityService.instance?.refreshOwnerControls()
                var failures = 0
                while (isActive && !ScreenPolicy.stopped.get()) {
                    val duration = runSession(configured, language, buffer, voice, shareAnswers, history, tasks)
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
                tasks.close()
                taskStatus.cancel()
                approvals.cancel()
                VoiceAudioLease.release(this@LiveVoiceService)
                job = null
                mutableState.value = mutableState.value.copy(active = false, transcript = "", taskSummary = "")
                stopSelf()
            }
        }
        job = work
        work.start()
        return START_NOT_STICKY
    }

    private suspend fun runSession(configured: FirebaseApp, language: VoiceProfile.Language, bufferMs: Int, voiceName: String?,
        shareAnswers: Boolean, history: MutableList<ChatMessage>, tasks: LiveTaskBroker): Long = coroutineScope {
        var session: LiveSession? = null
        val started = SystemClock.elapsedRealtime()
        var audioStarted = -1L
        val authority = LiveVoiceAuthority()
        val attempt = currentCoroutineContext()[Job]!!
        try {
            val ownerUi = LiveEagleOwnerUi(applicationContext, { mutableState.value.active && attempt.isActive },
                if (language == VoiceProfile.Language.MSA) VoiceSettings.Language.ARABIC else VoiceSettings.Language.LEBANESE,
                approvals::request, authority, shareAnswers, history, tasks,
                { mutableState.value.active && !ScreenPolicy.stopped.get() })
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
            mutableState.value = LiveSessionState(true, "متصل — جارٍ التحقق من الميكروفون",
                "اتصال: ${connectedMs}ms | مخزن مطلوب: ${bufferMs}ms", taskSummary = tasks.summary.value)
            val onTranscript: (Transcription?, Transcription?) -> Unit = { incoming, outgoing ->
                val now = SystemClock.elapsedRealtime() - started
                incoming?.text?.let { if (firstInput < 0) firstInput = now; input = (input + it).takeLast(500) }
                outgoing?.text?.let { if (firstOutput < 0) firstOutput = now; output = (output + it).takeLast(500) }
                if (attempt.isActive) mutableState.update { s -> s.copy(metrics =
                    "اتصال: ${connectedMs}ms | مخزن: ${bufferMs}ms | أول وارد: ${firstInput}ms | أول صادر: ${firstOutput}ms",
                    transcript = "أنت: $input\nEagle: $output") }
            }
            val transport = LiveDuplexTransport(bufferMs, authority, ownerUi::handle, onTranscript,
                { phase -> mutableState.update { it.copy(status = phase.label) } }, SystemClock::elapsedRealtime)
            // Runtime permission can be revoked after service start, especially during a reconnect.
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                throw SecurityException("RECORD_AUDIO unavailable")
            audioStarted = SystemClock.elapsedRealtime()
            android.util.Log.i("EagleLive", "DUPLEX_TRANSPORT_STARTED")
            transport.run(activeSession)
            android.util.Log.i("EagleLive", "AUDIO_CONVERSATION_ENDED")
            mutableState.value = mutableState.value.copy(status = "انتهت الجلسة الصوتية من المحرك. يمكنك البدء مجدداً.")
        } catch (_: TimeoutCancellationException) {
            mutableState.value = mutableState.value.copy(status = "انتهت مهلة الاتصال. تحقق من الشبكة وApp Check.")
        } catch (e: CancellationException) {
            mutableState.value = mutableState.value.copy(status = "متوقف.")
            throw e
        } catch (_: SecurityException) {
            mutableState.value = mutableState.value.copy(status = "إذن الميكروفون غير متاح — أعد تفعيله قبل البدء.")
        } catch (e: Exception) {
            mutableState.value = mutableState.value.copy(status = "تعذّر الاتصال أو الصوت: ${e.javaClass.simpleName}.")
        } finally {
            approvals.cancel()
            withContext(NonCancellable) { withTimeoutOrNull(3000L) { session?.close() } }
        }
        if (audioStarted < 0) 0L else SystemClock.elapsedRealtime() - audioStarted
    }

    // PendingIntent identity includes the URI, so an older notification keeps its original request ID.
    private fun approvalUri(id: Long): Uri =
        Uri.Builder().scheme(APPROVAL_SCHEME).authority(approvalSession).appendPath(id.toString()).build()

    private fun approvalAction(id: Long, action: String, label: String): Notification.Action {
        val reply = Intent(action).setPackage(packageName).setData(approvalUri(id)).putExtra(APPROVAL_ID, id)
        val pending = PendingIntent.getBroadcast(this, ID, reply, PendingIntent.FLAG_IMMUTABLE)
        return Notification.Action.Builder(null, label, pending).build()
    }

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(this, ID, reviewIntent(this), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, ID + 1, Intent(this, LiveVoiceService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val pending = approvals.pending.value
        val builder = Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Eagle AI — الصوت")
            .setContentText(if (pending != null) "طلب موافقة — اضغط لعرض التفاصيل في Eagle" else listOf(mutableState.value.status.ifBlank { "جلسة صوتية نشطة — اضغط للعودة" },
                mutableState.value.taskSummary).filter { it.isNotBlank() }.joinToString(" | "))
            .setContentIntent(open)
        if (pending != null) {
            // Approval must show the exact full request. The private notification offers rejection
            // or opens Eagle's secure approval dialog, not an unlabelled blanket approval.
            builder.addAction(Notification.Action.Builder(null, "عرض وموافقة", reviewPendingIntent(pending.id)).build())
                .addAction(approvalAction(pending.id, REJECT, "رفض"))
        }
        return builder.addAction(Notification.Action.Builder(null, "إيقاف", stop).build())
            .setOngoing(true).setVisibility(Notification.VISIBILITY_PRIVATE).build()
    }

    private fun reviewPendingIntent(id: Long): PendingIntent = PendingIntent.getActivity(this, APPROVAL_NOTICE_ID,
        reviewIntent(this).setData(approvalUri(id)), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** A distinct, user-visible alert even when the owner is looking at another app.
     * No private request text is exposed in the notification, and tapping it is not approval.
     */
    private fun publishApprovalNotice(request: LiveApprovalQueue.Request?) {
        runCatching {
            val manager = getSystemService(NotificationManager::class.java)
            if (request == null) manager.cancel(APPROVAL_NOTICE_ID)
            else {
                val review = reviewPendingIntent(request.id)
                manager.notify(APPROVAL_NOTICE_ID, Notification.Builder(this, APPROVAL_CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle("Eagle — موافقتك مطلوبة")
                    .setContentText("افتح الطلب لمراجعة التفاصيل والموافقة أو الرفض.")
                    .setCategory(Notification.CATEGORY_EVENT)
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setContentIntent(review)
                    .addAction(Notification.Action.Builder(null, "عرض وموافقة", review).build())
                    .addAction(approvalAction(request.id, REJECT, "رفض"))
                    .setOngoing(true).build())
            }
        }.onFailure { android.util.Log.w("EagleLive", "APPROVAL_NOTICE_UNAVAILABLE") }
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
        unregisterReceiver(approvalReceiver)
        ScreenPolicy.removeStopListener(stopListener)
        approvals.cancel(); scope.cancel()
        publishApprovalNotice(null)
        if (job == null) VoiceAudioLease.release(this)
        if (foregroundStarted) stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
