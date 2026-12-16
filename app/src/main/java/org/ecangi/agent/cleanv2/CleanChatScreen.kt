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
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.ecangi.agent.iaaa.live.LiveExecutionJournal
import org.ecangi.agent.cleanv2.components.*
import org.ecangi.agent.cleanv2.live.*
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
        org.ecangi.agent.iaaa.diag.Diagnostics.install(this); org.ecangi.agent.iaaa.diag.DiagnosticsWorker.schedule(this); org.ecangi.agent.iaaa.cognitive.Proactive.schedule(this)   // Phase 5A; morning note
        Thread { org.ecangi.agent.iaaa.schedule.ScheduledWorker.planAll(applicationContext) }.start()  // reminders re-planned on every open
        if (savedInstanceState == null) IncomingShare.accept(intent)
        window.statusBarColor = android.graphics.Color.rgb(230, 244, 254)   // owner's sky-blue light theme
        window.navigationBarColor = android.graphics.Color.WHITE
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true; isAppearanceLightNavigationBars = true
        }
        setContent { EagleVisualTheme { CleanChatScreen() } }
    }
    override fun onNewIntent(intent: android.content.Intent) { super.onNewIntent(intent); IncomingShare.accept(intent) }
}
@Composable
fun CleanChatScreen() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope(); val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val initialSessions = remember(context) { ChatHistoryManager.loadSessions(context) }
    var sessions by remember(context) { mutableStateOf(initialSessions) }
    var currentSessionId by remember(context) { mutableStateOf(
        ChatHistoryManager.startupSession(initialSessions)?.id ?: UUID.randomUUID().toString()) }
    var messages by remember(context) { mutableStateOf(
        ChatHistoryManager.startupSession(initialSessions)?.messages ?: emptyList<ChatMessage>()) }
    var input by remember { mutableStateOf("") }
    var selectedAttachment by remember { mutableStateOf<String?>(null) }; var newlyAttached by remember { mutableStateOf(false) }
    var failedSend by remember { mutableStateOf(SendPlan.interrupted(messages)) }
    var busy by remember { mutableStateOf(false) }
    var runningJob by remember { mutableStateOf<Job?>(null) }
    var liveJournal by remember(currentSessionId) { mutableStateOf<LiveExecutionJournal?>(null) }
    val stopController = remember { StopController() }
    var voiceActive by remember { mutableStateOf(false) }
    var speaking by remember { mutableStateOf(false) }
    val sourceFlow = remember { AnswerSourceFlow() }
    val sourceLines = remember { mutableStateMapOf<ChatMessage, List<AnswerSourceFlow.Line>>() }
    val citedAnswers = remember { mutableStateMapOf<ChatMessage, CitedAnswerVerifier.Result>() }
    var error by remember { mutableStateOf((StorageRecovery.takeNotes() + listOfNotNull(failedSend?.let { SendPlan.interruptedNotice(it.message.content) })).joinToString(" ")) }
    var showSettings by remember { mutableStateOf(false) }
    var showMemory by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var keyDraft by remember { mutableStateOf("") }
    var keyPresent by remember { mutableStateOf(false) }
    var settingsError by remember { mutableStateOf("") }
    val keyStore = remember(context) { GroqKeyStore(context, "deepseek") }
    val memory = remember(context) { MemoryProvider.getOrInit {
        File(context.filesDir, "sovereign_memory.json") } }
    val approvals = remember { SessionToolApproval({ org.ecangi.agent.iaaa.documents.DocumentsModule.approvalPreview(it) }) { args -> forgetPreview(memory, args) } }
    val pending by approvals.pending.collectAsState()
    val ttsManager = remember(context) { TtsManager(context) }
    val outputMuted by ttsManager.outputMuted.collectAsState()
    DisposableEffect(ttsManager) { onDispose { stopController.stopAll(); TemporaryChat.clear(context); ttsManager.shutdown() } }
    var temporaryId by remember { mutableStateOf<String?>(null) }
    var followUps by remember { mutableStateOf(emptyList<String>()) }
    fun openChat(id: String, msgs: List<ChatMessage>) {  // new chat, temporary chat or one from the history
        stopController.stopAll(); TemporaryChat.clear(context); currentSessionId = id; messages = msgs; sourceLines.clear(); citedAnswers.clear()
        input = ""; selectedAttachment = null; failedSend = SendPlan.interrupted(msgs); error = failedSend?.let { SendPlan.interruptedNotice(it.message.content) }.orEmpty(); followUps = emptyList()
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
        share.file?.let { uri -> val target = currentSessionId; if (!TemporaryChat.saved(target, temporaryId)) { error = TemporaryChat.ATTACHMENTS_UNAVAILABLE; return@collect }; withContext(Dispatchers.IO) { FilePickerHelper.copyUriToDocuments(context, uri) }.let { if (target == currentSessionId) { if (it != null) { selectedAttachment = it; newlyAttached = true } else error = "تعذّر استلام الملف" } } } } }
    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null && TemporaryChat.saved(currentSessionId, temporaryId)) scope.launch {
            val target = currentSessionId; val name = withContext(Dispatchers.IO) {
                FilePickerHelper.copyUriToDocuments(context, uri)
            }
            if (target != currentSessionId) return@launch else if (name != null) { selectedAttachment = name; newlyAttached = true }
            else error = "File import failed"
        }
    }
    val voiceSession = remember(context) { VoiceInputSession(context, stopController) }
    val talk = remember(ttsManager) { VoiceConversation(ttsManager, stopController, context) }
    val live = remember(context) { LiveVoiceController(context, scope, stopController) }; BindLiveToForeground(live)
    LaunchedEffect(currentSessionId) { live.resultBinding.invalidate() }; lateinit var sendFromVoice: () -> Unit
    fun startVoice() { if (voiceActive) { voiceSession.stop(); voiceActive = false } else voiceSession.start({ voiceActive = it },
        { input = ContinuousRecognizer.append(input, it); if (talk.active && !busy) talk.heard(input) { if (!busy) { voiceSession.stop(); voiceActive = false; sendFromVoice() } } },
        { talk.end(); error = VoiceSettings.problem(it) ?: "تعذّر الإدخال الصوتي (رمز $it)" }, onSpeaking = talk::speaking) }
    var permissionSession by remember { mutableStateOf<String?>(null) }
    var talkAfterPermission by remember { mutableStateOf(false) }
    val startSelectedTalk = { voice: LiveVoice? -> val selectedSession = currentSessionId; startOwnerVoice(voice, live, talk, voiceSession, ttsManager, { voiceActive = false; speaking = false }, { if (!voiceActive) startVoice() }, { draft -> if (currentSessionId == selectedSession && canReviewLiveDraft(busy, input, selectedAttachment, pending != null)) { live.resultBinding.preview(selectedSession, draft.ownerWords.trim()); input = draft.ownerWords; error = context.getString(R.string.gemini_live_review) } else error = context.getString(R.string.gemini_live_draft_busy) }, { error = it }, context, !TemporaryChat.saved(currentSessionId, temporaryId)) }
    val voicePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (permissionSession == currentSessionId) {
            if (!it) error = "إذن الميكروفون مطلوب" else if (talkAfterPermission) { if (live.permissionPending) startSelectedTalk(live.pendingVoice) } else if (!live.active) startVoice()
        }
        permissionSession = null; talkAfterPermission = false; live.pendingVoice = null; live.permissionPending = false
    }
    fun sendMessage(retry: SendPlan.Failed? = null) {
        if (busy) return; live.stopInput()
        val plan = if (retry != null) SendPlan.retry(messages, retry)
            else SendPlan.fresh(messages, input, selectedAttachment) ?: return
        val prompt = plan.prompt
        val previous = plan.previous
        val attachment = plan.attachment; val attachedThisSend = retry == null && newlyAttached && attachment != null
        if (retry == null) { selectedAttachment = null; input = "" }
        failedSend = null; error = ""; followUps = emptyList()
        busy = true
        val sessionId = currentSessionId; val temporary = !TemporaryChat.saved(sessionId, temporaryId)
        val spokenTicket = live.resultBinding.begin(sessionId, prompt, attachment != null, retry != null)
        val journal = LiveExecutionJournal(UUID.randomUUID().toString()); liveJournal = journal
        runningJob = scope.launch(start = CoroutineStart.LAZY) {
            var answered = false; var spokenStatus = LiveVoiceResultStatus.NO_RECEIPT
            try {
                val firstSnapshot = upsertMessages(plan.messages)
                withContext(Dispatchers.IO) {
                    org.ecangi.agent.iaaa.screen.ScreenPolicy.attach(context); if (!temporary) ChatHistoryManager.saveSessions(context, firstSnapshot)
                }
                // «فعّل الخدمة» is answered by Eagle itself: only the owner's direct order lifts Stop.
                val assistant = (if (temporary) null else org.ecangi.agent.iaaa.screen.EnableService.reply(prompt, voice = talk.active, channel = "chat-talk"))?.let { ChatMessage("assistant", it) } ?: run {
                val reply = org.ecangi.agent.iaaa.cite.AssessmentTurns.owned { turn ->   // C5: verdicts owned run..reply
                val response = withContext(Dispatchers.IO + journal + org.ecangi.agent.iaaa.tools.PdfOcrRequest.Budget() + if (temporary) TemporaryChat else kotlin.coroutines.EmptyCoroutineContext) {
                    ChatTurn.run(context, memory, approvals, prompt, previous, turn) { if (temporary) prompt else FilePickerHelper.preparePrompt(context, prompt, attachment, attachedThisSend) }
                }
                if (spokenTicket != null) spokenStatus = LiveVoiceResultStatus.from(ExecutionOutcomeGuard.assess(response.toolResults).map { it.status.name })
                withContext(Dispatchers.Default) { ChatTurn.reply(response, sourceFlow, { code -> context.getString(R.string.answer_failed, code) }, question = prompt) { coroutineContext.ensureActive() } } }
                check(currentSessionId == sessionId) { "Session changed during request" }
                reply.lines?.let { sourceLines[reply.message] = it }
                reply.cited?.let { citedAnswers[reply.message] = it }
                reply.message }
                coroutineContext.ensureActive(); check(currentSessionId == sessionId) { "Session changed during request" }
                check(assistant.content.isNotBlank() || assistant.outputs.isNotEmpty()) { "Empty response" }
                val finalSnapshot = upsertMessages(messages + assistant); answered = true
                if (!temporary && !withContext(Dispatchers.IO) { ChatHistoryManager.saveSessions(context, finalSnapshot) }) error = "تعذّر حفظ المحادثة على الهاتف."
                if (spokenTicket != null) live.readReviewedResult(spokenTicket, currentSessionId, spokenStatus, ttsManager) { error = readAloudError(ToolLimitEnding.languageOf(prompt)) }
                else talk.answered(assistant.content, { if (!voiceActive) startVoice() }) { error = readAloudError(ToolLimitEnding.languageOf(prompt)) }
                if (!talk.active && !temporary) scope.launch { withContext(Dispatchers.IO) { org.ecangi.agent.iaaa.screen.ScreenPolicy.stoppable { ChatSuggestions.suggest(ModelProviderFactory.create(context), prompt, assistant.content) } }
                    .let { if (currentSessionId == sessionId && messages.lastOrNull() == assistant && !busy) followUps = it } }
                    .also { job -> stopController.register("suggest") { job.cancel() } }
            } catch (e: CancellationException) {
                if (currentSessionId == sessionId) { if (!answered) failedSend = SendPlan.Failed(plan.user, attachment, interrupted = true)
                    error = if (org.ecangi.agent.iaaa.screen.ScreenPolicy.stopped.get()) "الخدمة متوقفة. اضغط «تفعيل الخدمة» ثم أعد المحاولة." else "تم إيقاف الطلب" }
            } catch (e: Exception) {
                if (currentSessionId == sessionId) { if (!answered) failedSend = SendPlan.Failed(plan.user, attachment, interrupted = true); error = ChatErrorText.forError(e, prompt) }
                talk.end()
            } finally {
                try { if (spokenTicket != null) live.resultBinding.invalidate(); journal.endObservation() } finally { stopController.remove("chat"); runningJob = null; busy = false }
            }
        }
        stopController.register("chat") { runningJob?.cancel() }; runningJob?.start()
    }
    sendFromVoice = { sendMessage() }
    val toggleTalk: () -> Unit = { when { live.active -> live.stop(); talk.active -> { talk.end(); if (voiceActive) startVoice() }; !busy && pending == null -> live.choosing = true } }; val chooseVoice: (LiveVoice?) -> Unit = { selected -> live.choosing = false; if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startSelectedTalk(selected) else { live.pendingVoice = selected; live.permissionPending = true; permissionSession = currentSessionId; talkAfterPermission = true; voicePermission.launch(Manifest.permission.RECORD_AUDIO) } }
    if (live.choosing) LiveVoiceChooser({ live.choosing = false }, { chooseVoice(null) }, { chooseVoice(it) })
    val showHome = messages.isEmpty() && !busy
    val drawer = rememberDrawerState(DrawerValue.Closed); var tasksRequest by remember { mutableIntStateOf(0) }; var longTasksRequest by remember { mutableIntStateOf(0) }
    val openSettings = { settingsError = ""; keyDraft = ""
        keyPresent = try { keyStore.read().isNotBlank() } catch (_: Exception) { settingsError = "Secure storage unavailable"; false }
        showSettings = true }
    ModalNavigationDrawer(drawerState = drawer, drawerContent = {
        EagleDrawerContent(temporaryId == currentSessionId, outputMuted, onEntry = { entry -> scope.launch { drawer.close() }; when (entry) {
            DrawerEntry.CHATS -> if (!busy) showHistory = true
            DrawerEntry.TEMPORARY -> if (!busy) UUID.randomUUID().toString().let { temporaryId = it; openChat(it, emptyList()) }
            DrawerEntry.MEMORY -> showMemory = true
            DrawerEntry.BACKGROUND_TASKS -> tasksRequest++
            DrawerEntry.LONG_TASKS -> longTasksRequest++
            DrawerEntry.VOICE -> ttsManager.toggleOutputMuted()
            DrawerEntry.SETTINGS -> openSettings()
        }; Unit }) { OutputFilesRow(context, export) { error = it }; PhotoWorkspacePanel(approvalDialogOpen = pending != null) }
    }) {
    Scaffold(containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = { ChatTopBar(onOpenMenu = { scope.launch { drawer.open() } }, onNewChat = { if (!busy) openChat(UUID.randomUUID().toString(), emptyList()) }, busy = busy) },
        bottomBar = {
            Column {
                if (busy) Text(androidx.compose.ui.res.stringResource(R.string.chat_thinking), Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.primary)
                if (error.isNotBlank()) Text(error,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 12.dp))
                ServiceStoppedBar(); VoiceOrb(listening = voiceActive || talk.active || live.active, speaking = speaking); live.answeredBy?.let { Text(context.getString(R.string.gemini_live_answered_by, it.id), Modifier.padding(horizontal = 12.dp)) }
                if (temporaryId == currentSessionId) Text(TemporaryChat.BANNER, Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.tertiary)
                BackgroundTaskInputs(tasksRequest = tasksRequest, longTasksRequest = longTasksRequest,
                    input = input, onInputChange = { input = it }, busy = busy,
                    onSend = { keyboard?.hide(); if (voiceActive) startVoice(); sendMessage() }, onNormalStop = { live.stop(); stopController.stopAll() },
                    auxiliaryBusy = speaking, listening = voiceActive,
                    onAttach = { if (TemporaryChat.saved(currentSessionId, temporaryId)) fileLauncher.launch("*/*") else error = TemporaryChat.ATTACHMENTS_UNAVAILABLE }, attachment = selectedAttachment, onRemoveAttachment = { selectedAttachment = null },
                    onVoice = voice@{
                        if (live.active) { live.stop(); return@voice }
                        if (talk.active) { talk.end(); if (voiceActive) startVoice() }
                        else if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                            startVoice()
                        else { permissionSession = currentSessionId; voicePermission.launch(Manifest.permission.RECORD_AUDIO) }
                    },
                    onError = { error = it }, talking = talk.active, approvalDialogOpen = pending != null,
                    onTalk = toggleTalk, showLongTaskEntry = false)
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            liveJournal?.let { journal -> LiveWorkspacePanel(journal.events.collectAsState().value, approvalDialogOpen = pending != null) }
            ChatThreadNavigation(currentSessionId, messages, busy, modifier = Modifier.weight(1f), approvalDialogOpen = pending != null,
                accessory = { if (!showHome) ApprovedAvatarPortrait(listening = voiceActive, portraitSize = 42.dp, canSwitch = false) },
                emptyContent = { ChatEmptyState(toggleTalk, { input = it }, voiceActive || live.active, talk.active || live.active, pending != null, showSavedTasks = TemporaryChat.saved(currentSessionId, temporaryId)) { tile ->
                    PhotoWorkspacePanel(tile, approvalDialogOpen = pending != null, asTile = true)
                } }, footer = {
                    if (!busy) {
                        org.ecangi.agent.cleanv2.components.ComposioConnectCard(liveJournal, inChat = true)
                        FollowUpChips(followUps) { input = it; followUps = emptyList() }
                    }
                }
            ) { msg ->
                ChatMessageItem(msg, onSpeak = speak@{ spoken ->
                    if (live.active) { live.stop(); return@speak }
                    if (ttsManager.outputMuted.value) return@speak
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
                    onRetry = failedSend?.takeIf { it.message == msg && !busy }?.let { f -> { sendMessage(f) } }, retryStatus = failedSend?.takeIf { it.message == msg && it.interrupted }?.let { SendPlan.interruptedLabel(msg.content) },
                    onRegenerate = SendPlan.regenerate(messages)?.takeIf { msg == messages.lastOrNull() && !busy }?.let { f -> { sendMessage(f) } },
                    onEdit = if (msg.role == "user" && !busy) { { input = msg.content; selectedAttachment = msg.attachment; newlyAttached = false } } else null, temporary = temporaryId == currentSessionId)
            }
        }
    } }
    if (showHistory) HistoryDialog(
        sessions = sessions, activeRequest = currentSessionId.takeIf { busy }, onChanged = { sessions = it; if (it.any { chat -> chat.id == currentSessionId && chat.trashed }) openChat(UUID.randomUUID().toString(), emptyList()) },
        onSelect = { chosen ->
            if (!busy) { openChat(chosen.id, chosen.messages); showHistory = false }
        },
        onDismiss = { showHistory = false }
    )
    pending?.let { request -> key(request.id) {
        ToolApprovalDialog(request, { id, allowed -> approvals.decide(id, allowed) },
            onStop = { stopController.stopAll() })
    } }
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
