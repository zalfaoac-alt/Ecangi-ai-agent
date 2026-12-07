package org.ecangi.agent.cleanv2
import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.onEach
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.ecangi.agent.iaaa.live.LiveExecutionJournal
import org.ecangi.agent.cleanv2.components.*
import org.ecangi.agent.iaaa.*
import org.ecangi.agent.iaaa.tools.*
import java.io.File
import java.util.UUID
class CleanChatActivity : ComponentActivity() {
    private val unlock = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == RESULT_OK) { AppLock.awaySince = System.currentTimeMillis() + AppLock.GRACE_MS; window.decorView.alpha = 1f } else { AppLock.awaySince = null; finish() }
    }
    override fun onStart() {  // Optional lock (Settings): the phone's fingerprint / PIN on opening or after a minute away.
        super.onStart()
        val on = AppLock.enabled(this)
        if (on) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        if (AppLock.awaySince != AppLock.PROMPTING && AppLock.shouldLock(on, AppLock.phoneSecure(this), AppLock.awaySince, System.currentTimeMillis()))
            AppLock.intent(this)?.let { AppLock.awaySince = AppLock.PROMPTING; window.decorView.alpha = 0f; unlock.launch(it) }
    }
    override fun onStop() { super.onStop(); if (!isChangingConfigurations && AppLock.awaySince != AppLock.PROMPTING) AppLock.awaySince = System.currentTimeMillis() }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(applicationContext) }; org.ecangi.agent.iaaa.deepmemory.DeviceKey.init(this)  // storage fails closed from here on
        org.ecangi.agent.iaaa.diag.Diagnostics.install(this); org.ecangi.agent.iaaa.diag.DiagnosticsWorker.schedule(this)   // Phase 5A
        Thread { org.ecangi.agent.iaaa.schedule.ScheduledWorker.planAll(applicationContext) }.start()  // reminders re-planned on every open
        if (savedInstanceState == null) IncomingShare.accept(intent)
        window.statusBarColor = android.graphics.Color.rgb(8, 27, 50)
        window.navigationBarColor = android.graphics.Color.rgb(3, 16, 31)
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false; isAppearanceLightNavigationBars = false
        }
        val drafts = androidx.lifecycle.ViewModelProvider(this)[ChatDraftSessionModel::class.java]; setContent { EagleVisualTheme { CleanChatScreen(drafts) { lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) &&
            getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked == false && window.decorView.alpha == 1f } } }
    }
    override fun onNewIntent(intent: android.content.Intent) { super.onNewIntent(intent); IncomingShare.accept(intent) }
}
@Composable
internal fun CleanChatScreen(drafts: ChatDraftSessionModel, ownerAvailable: () -> Boolean = { true }) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope(); val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val initialSessions = remember(context) { ChatHistoryManager.loadSessions(context) }
    var sessions by remember(context) { mutableStateOf(initialSessions) }
    val opening = remember(drafts, initialSessions) { drafts.reopen(initialSessions) }
    var currentSessionId by drafts::sessionId
    var messages by remember(drafts, opening) { mutableStateOf(opening?.messages ?: emptyList<ChatMessage>()) }
    var input by drafts::draftText
    var selectedAttachment by drafts::attachmentName
    var failedSend by remember { mutableStateOf<SendPlan.Failed?>(null) }
    var busy by remember { mutableStateOf(false) }
    var runningJob by remember { mutableStateOf<Job?>(null) }
    var liveJournal by remember(currentSessionId) { mutableStateOf<LiveExecutionJournal?>(null) }
    val stopController = remember { StopController() }
    var voiceActive by remember { mutableStateOf(false) }
    var speaking by remember { mutableStateOf(false) }
    val sourceFlow = remember { AnswerSourceFlow() }
    val sourceLines = remember { mutableStateMapOf<ChatMessage, List<AnswerSourceFlow.Line>>() }
    val citedAnswers = remember { mutableStateMapOf<ChatMessage, CitedAnswerVerifier.Result>() }
    // A damaged data file found while loading is reported once, never hidden.
    var error by remember { mutableStateOf(StorageRecovery.takeNotes().joinToString(" ")) }
    var showSettings by remember { mutableStateOf(false) }
    var showMemory by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var keyDraft by remember { mutableStateOf("") }
    var keyPresent by remember { mutableStateOf(false) }
    var settingsError by remember { mutableStateOf("") }
    val keyStore = remember(context) { GroqKeyStore(context, "deepseek") }
    val memory = remember(context) { MemoryProvider.getOrInit {
        File(context.filesDir, "sovereign_memory.json") } }
    val approvals = remember { SessionToolApproval.forChat(ownerAvailable) }
    val publishedApprovals = remember(approvals) {
        approvals.pending.onEach { request ->
            android.util.Log.i("EagleApprovalD1", "actual collector gate=${System.identityHashCode(approvals)} event=${request?.id?.hashCode()} main=${android.os.Looper.myLooper() == android.os.Looper.getMainLooper()}")
        }
    }
    val pending by publishedApprovals.collectAsState(initial = approvals.pending.value)
    DisposableEffect(approvals) {
        android.util.Log.i("EagleApprovalD1", "approval collector surface entered gate=${System.identityHashCode(approvals)}")
        onDispose { android.util.Log.i("EagleApprovalD1", "approval collector surface left gate=${System.identityHashCode(approvals)}") }
    }
    val ttsManager = remember(context) { TtsManager(context) }
    val outputMuted by ttsManager.outputMuted.collectAsState(); val voicePlaying by ttsManager.playing.collectAsState()
    DisposableEffect(ttsManager) { onDispose { approvals.close(); stopController.stopAll(); TemporaryChat.clear(context); ttsManager.shutdown() } }
    var temporaryId by drafts::temporaryId
    var followUps by remember { mutableStateOf(emptyList<String>()) }
    fun openChat(id: String, msgs: List<ChatMessage>) {  // new chat, temporary chat or one from the history
        stopController.stopAll(); TemporaryChat.clear(context); currentSessionId = id; messages = msgs; sourceLines.clear(); citedAnswers.clear()
        input = ""; selectedAttachment = null; failedSend = null; error = ""; followUps = emptyList()
        android.util.Log.i("EagleDraftProbe", "openChat private=${temporaryId == id} model=${System.identityHashCode(drafts)}")
    }
    fun upsertMessages(next: List<ChatMessage>): List<ChatSession> {
        messages = next
        if (!TemporaryChat.saved(currentSessionId, temporaryId)) return sessions  // never written to the history
        val session = sessions.firstOrNull { it.id == currentSessionId }?.copy(messages = next, updatedAt = System.currentTimeMillis())
            ?: ChatSession(currentSessionId, ChatHistoryManager.titleFor(next), next, System.currentTimeMillis())
        sessions = ChatHistoryManager.upsert(sessions, session)
        return sessions
    }
    val export = rememberExport(context) { error = it }
    org.ecangi.agent.cleanv2.components.MissedRemindersDialog()   // kept until he says he has seen them
    LaunchedEffect(Unit) { IncomingShare.shares.collect { share ->  // "Share → Eagle" from another app
        share ?: return@collect; IncomingShare.taken()
        share.text?.let { input = ContinuousRecognizer.append(input, it) }
        share.file?.let { uri -> val target = currentSessionId; if (!TemporaryChat.saved(target, temporaryId)) { error = TemporaryChat.ATTACHMENTS_UNAVAILABLE; return@collect }; withContext(Dispatchers.IO) { FilePickerHelper.copyUriToDocuments(context, uri) }.let { if (target == currentSessionId) { if (it != null) selectedAttachment = it else error = "تعذّر استلام الملف" } } } } }
    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null && TemporaryChat.saved(currentSessionId, temporaryId)) scope.launch {
            val target = currentSessionId; val name = withContext(Dispatchers.IO) {
                FilePickerHelper.copyUriToDocuments(context, uri)
            }
            if (target != currentSessionId) return@launch else if (name != null) selectedAttachment = name
            else error = "File import failed"
        }
    }
    val voiceSession = remember(context) { VoiceInputSession(context, stopController) }
    val talk = remember(ttsManager) { VoiceConversation(ttsManager, stopController, context) }
    LaunchedEffect(pending?.id, talk.active, voiceActive, outputMuted) { talk.observeApproval(pending?.id, voiceActive, ToolLimitEnding.languageOf(messages.lastOrNull { it.role == "user" }?.content.orEmpty())) }
    lateinit var sendFromVoice: () -> Unit
    fun startVoice() { if (voiceActive) { voiceSession.stop(); voiceActive = false } else voiceSession.start({ voiceActive = it },
        { input = ContinuousRecognizer.append(input, it); if (talk.active && !busy) talk.heard(input) { if (!busy) { voiceSession.stop(); voiceActive = false; sendFromVoice() } } },
        { talk.end(); error = VoiceSettings.problem(it) ?: "تعذّر الإدخال الصوتي (رمز $it)" }, onSpeaking = talk::speaking) }
    var permissionSession by remember { mutableStateOf<String?>(null) }; var talkAfterPermission by remember { mutableStateOf(false) }
    val voicePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (permissionSession == currentSessionId) {
            if (!it) error = "إذن الميكروفون مطلوب" else if (talkAfterPermission) talk.start { if (!voiceActive) startVoice() } else startVoice()
        }
        permissionSession = null; talkAfterPermission = false
    }
    fun sendMessage(retry: SendPlan.Failed? = null) {
        android.util.Log.i("EagleApprovalD1", "send entry busy=$busy inputLength=${input.length}")
        if (busy) return
        val plan = if (retry != null) SendPlan.retry(messages, retry)
            else SendPlan.fresh(messages, input, selectedAttachment) ?: return
        android.util.Log.i("EagleApprovalD1", "send plan created")
        val prompt = plan.prompt
        val previous = plan.previous
        val attachment = plan.attachment
        if (retry == null) { selectedAttachment = null; input = "" }
        failedSend = null
        error = ""
        followUps = emptyList()
        busy = true
        val sessionId = currentSessionId; val temporary = !TemporaryChat.saved(sessionId, temporaryId)
        val journal = LiveExecutionJournal(UUID.randomUUID().toString()); liveJournal = journal
        val firstSnapshot = upsertMessages(plan.messages)
        runningJob = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    org.ecangi.agent.iaaa.screen.ScreenPolicy.attach(context); if (!temporary) ChatHistoryManager.saveSessions(context, firstSnapshot)
                }
                // «فعّل الخدمة» is answered by Eagle itself: only the owner's direct order lifts Stop.
                val assistant = (if (temporary) null else org.ecangi.agent.iaaa.screen.EnableService.reply(prompt, voice = talk.active, channel = "chat-talk"))?.let { ChatMessage("assistant", it) } ?: run {
                val response = withContext(Dispatchers.IO + journal + org.ecangi.agent.iaaa.tools.PdfOcrRequest.Budget() + if (temporary) TemporaryChat else kotlin.coroutines.EmptyCoroutineContext) {
                    android.util.Log.i("EagleApprovalD1", "chat turn entry")
                    ChatTurn.run(context, memory, approvals, prompt, previous) { if (temporary) prompt else FilePickerHelper.preparePrompt(context, prompt, attachment) }
                }
                val reply = withContext(Dispatchers.Default) {
                    ChatTurn.reply(response, sourceFlow, { code -> context.getString(R.string.answer_failed, code) }, question = prompt) { coroutineContext.ensureActive() }
                }
                check(currentSessionId == sessionId) { "Session changed during request" }
                reply.lines?.let { sourceLines[reply.message] = it }
                reply.cited?.let { citedAnswers[reply.message] = it }
                reply.message }
                talk.answered(assistant.content, { if (!voiceActive) startVoice() }) { error = readAloudError(ToolLimitEnding.languageOf(prompt)) }
                val finalSnapshot = upsertMessages(messages + assistant)
                if (!temporary) withContext(Dispatchers.IO) { ChatHistoryManager.saveSessions(context, finalSnapshot) }
                if (!talk.active && !temporary) scope.launch { withContext(Dispatchers.IO) { org.ecangi.agent.iaaa.screen.ScreenPolicy.stoppable { ChatSuggestions.suggest(ModelProviderFactory.create(context), prompt, assistant.content) } }
                    .let { if (currentSessionId == sessionId && messages.lastOrNull() == assistant && !busy) followUps = it } }
                    .also { job -> stopController.register("suggest") { job.cancel() } }
            } catch (e: CancellationException) {
                if (currentSessionId == sessionId) failedSend = SendPlan.Failed(plan.user, attachment)
                error = if (org.ecangi.agent.iaaa.screen.ScreenPolicy.stopped.get()) "الخدمة متوقفة. قل فعّل الخدمة قبل إعادة المحاولة." else "تم إيقاف الطلب"
            } catch (e: Exception) {
                talk.end()
                if (currentSessionId == sessionId) failedSend = SendPlan.Failed(plan.user, attachment)
                error = ChatErrorText.forError(e, prompt)
            } finally {
                journal.endObservation(); stopController.remove("chat")
                runningJob = null
                busy = false
            }
        }
        stopController.register("chat") { runningJob?.cancel() }
    }
    sendFromVoice = { sendMessage() }
    val toggleTalk: () -> Unit = { when {
        talk.active -> { talk.end(); if (voiceActive) startVoice() }
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED -> talk.start { if (!voiceActive) startVoice() }
        else -> { permissionSession = currentSessionId; talkAfterPermission = true; voicePermission.launch(Manifest.permission.RECORD_AUDIO) }
    } }
    val showHome = messages.isEmpty() && !busy
    Scaffold(containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
            ChatTopBar(
                onShowHistory = { if (!busy) showHistory = true },
                onNewChat = { if (!busy) openChat(UUID.randomUUID().toString(), emptyList()) },
                onTemporaryChat = { if (!busy) UUID.randomUUID().toString().let { temporaryId = it; openChat(it, emptyList()) } },
                onShowMemory = { showMemory = true },
                onShowSettings = {
                    settingsError = ""
                    keyDraft = ""
                    keyPresent = try { keyStore.read().isNotBlank() }
                        catch (_: Exception) {
                            settingsError = "Secure storage unavailable"
                            false
                        }
                    showSettings = true
                },
                busy = busy
            )
        },
        bottomBar = {
            Column {
                if (error.isNotBlank()) Text(error,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 12.dp))
                if (temporaryId == currentSessionId) Text(TemporaryChat.BANNER, Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.tertiary)
                OutputFilesRow(context, export) { error = it }
                BackgroundTaskInputs(
                    input = input, onInputChange = { input = it; android.util.Log.i("EagleDraftProbe", "editor length=${it.length} private=${temporaryId == currentSessionId} model=${System.identityHashCode(drafts)} main=${android.os.Looper.myLooper() == android.os.Looper.getMainLooper()}") }, busy = busy,
                    onSend = { keyboard?.hide(); if (voiceActive) startVoice(); sendMessage() }, onNormalStop = { stopController.stopAll() },
                    auxiliaryBusy = speaking, listening = voiceActive, allowTaskPersistence = TemporaryChat.saved(currentSessionId, temporaryId),
                    onAttach = { if (TemporaryChat.saved(currentSessionId, temporaryId)) fileLauncher.launch("*/*") else error = TemporaryChat.ATTACHMENTS_UNAVAILABLE }, attachment = selectedAttachment, onRemoveAttachment = { selectedAttachment = null },
                    onVoice = {
                        if (talk.active) { talk.end(); if (voiceActive) startVoice() }
                        else if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                            startVoice()
                        else { permissionSession = currentSessionId; voicePermission.launch(Manifest.permission.RECORD_AUDIO) }
                    },
                    taskAccessory = { if (!showHome) key(currentSessionId) { PhotoWorkspacePanel(approvalDialogOpen = pending != null) } },
                    onError = { error = it }, talking = talk.active, approvalDialogOpen = pending != null,
                    onTalk = toggleTalk, showLongTaskEntry = !showHome, outputMuted = outputMuted, onMute = ttsManager::toggleOutputMuted)
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            liveJournal?.let { journal -> LiveWorkspacePanel(journal.events.collectAsState().value, approvalDialogOpen = pending != null) }
            ChatThreadNavigation(currentSessionId, messages, busy, modifier = Modifier.weight(1f), approvalDialogOpen = pending != null,
                accessory = { if (!showHome) ApprovedAvatarPortrait(listening = voiceActive, playing = voicePlaying && !outputMuted, portraitSize = 42.dp, canSwitch = false) },
                emptyContent = { ChatEmptyState(toggleTalk, { input = it }, voiceActive, talk.active, pending != null, playing = voicePlaying && !outputMuted, showSavedTasks = TemporaryChat.saved(currentSessionId, temporaryId)) { tile ->
                    PhotoWorkspacePanel(tile, approvalDialogOpen = pending != null, asTile = true)
                } }, footer = {
                    if (busy) Text("Thinking...", color = MaterialTheme.colorScheme.primary)
                    else FollowUpChips(followUps) { input = it; followUps = emptyList() }
                }
            ) { msg ->
                ChatMessageItem(msg, onSpeak = { spoken ->
                    if (ttsManager.outputMuted.value) return@ChatMessageItem
                    if (talk.active) { talk.end(); if (voiceActive) startVoice() }  // one voice at a time; the mic never hears it
                    speaking = true
                    stopController.register("tts") { ttsManager.stop(); speaking = false }
                    val lang = ToolLimitEnding.languageOf(messages.lastOrNull { it.role == "user" }?.content ?: spoken)
                    ttsManager.speak(spoken) { failed ->
                        speaking = false; stopController.remove("tts")
                        if (failed) error = readAloudError(lang)
                    }
                },
                    sourceLines = if (msg.role == "assistant") sourceLines[msg] else null,
                    cited = if (msg.role == "assistant") citedAnswers[msg] else null,
                    onRetry = failedSend?.takeIf { it.message == msg && !busy }?.let { f -> { sendMessage(f) } },
                    onRegenerate = SendPlan.regenerate(messages)?.takeIf { msg == messages.lastOrNull() && !busy }?.let { f -> { sendMessage(f) } },
                    onEdit = if (msg.role == "user" && !busy) { { input = msg.content; selectedAttachment = msg.attachment } } else null, temporary = temporaryId == currentSessionId)
            }
        }
    }
    if (showHistory) HistoryDialog(
        sessions = sessions, activeRequest = currentSessionId.takeIf { busy }, onChanged = { sessions = it; if (it.any { chat -> chat.id == currentSessionId && chat.trashed }) openChat(UUID.randomUUID().toString(), emptyList()) },
        onSelect = { chosen ->
            if (!busy) { openChat(chosen.id, chosen.messages); showHistory = false }
        },
        onDismiss = { showHistory = false }
    )
    pending?.let { request ->
        SideEffect { if (request.tool == "save_to_file") android.util.Log.i("EagleApprovalD1", "screen committed pending save event=${request.id.hashCode()}") }
        ToolApprovalDialog(request, approvals::decide, stopController::stopAll,
            outputMuted = outputMuted, onToggleOutputMute = ttsManager::toggleOutputMuted)
    }
    if (showMemory) MemoryDialog(memory, SourceLedger(context.filesDir), onDismiss = { showMemory = false })
    if (showSettings) ChatSettingsDialog(
        keyPresent = keyPresent,
        keyDraft = keyDraft,
        settingsError = settingsError,
        onDraftChange = { keyDraft = it },
        onSave = {
            if (keyDraft.isBlank()) settingsError = "Enter a key."
            else try {
                val value = keyDraft.trim()
                keyStore.save(value)
                check(keyStore.read() == value)
                keyDraft = ""
                showSettings = false
            } catch (e: Exception) {
                settingsError = "Secure key save failed: " + e.javaClass.simpleName
            }
        },
        onDismiss = { showSettings = false }
    )
}
