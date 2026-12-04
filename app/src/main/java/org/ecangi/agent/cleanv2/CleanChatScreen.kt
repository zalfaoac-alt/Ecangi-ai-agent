package org.ecangi.agent.cleanv2
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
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
    override fun onResume() { super.onResume(); org.ecangi.agent.iaaa.execution.AppPresence.onScreen.set(true) }; override fun onPause() { org.ecangi.agent.iaaa.execution.AppPresence.onScreen.set(false); super.onPause() }
    override fun onStop() { super.onStop(); if (!isChangingConfigurations && AppLock.awaySince != AppLock.PROMPTING) AppLock.awaySince = System.currentTimeMillis() }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(applicationContext) }; org.ecangi.agent.iaaa.deepmemory.DeviceKey.init(this)  // storage fails closed from here on
        org.ecangi.agent.iaaa.diag.Diagnostics.install(this); org.ecangi.agent.iaaa.diag.DiagnosticsWorker.schedule(this)   // Phase 5A
        Thread { org.ecangi.agent.iaaa.schedule.ScheduledWorker.planAll(applicationContext) }.start()  // reminders re-planned on every open
        if (savedInstanceState == null) IncomingShare.accept(intent)
        setContent { MaterialTheme { CleanChatScreen() } }
    }
    override fun onNewIntent(intent: android.content.Intent) { super.onNewIntent(intent); IncomingShare.accept(intent) }
}
@Composable
fun CleanChatScreen() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val scroll = rememberLazyListState()
    val initialSessions = remember(context) { ChatHistoryManager.loadSessions(context) }
    var sessions by remember(context) { mutableStateOf(initialSessions) }
    var currentSessionId by remember(context) { mutableStateOf(
        initialSessions.firstOrNull()?.id ?: UUID.randomUUID().toString()) }
    var messages by remember(context) { mutableStateOf(
        initialSessions.firstOrNull()?.messages ?: emptyList<ChatMessage>()) }
    var input by remember { mutableStateOf("") }
    var selectedAttachment by remember { mutableStateOf<String?>(null) }
    var failedSend by remember { mutableStateOf<SendPlan.Failed?>(null) }
    var busy by remember { mutableStateOf(false) }
    var runningJob by remember { mutableStateOf<Job?>(null) }
    val stopController = remember { StopController() }
    var speaking by remember { mutableStateOf(false) }
    val sourceFlow = remember { AnswerSourceFlow() }
    val sourceLines = remember { mutableStateMapOf<ChatMessage, List<AnswerSourceFlow.Line>>() }
    val citedAnswers = remember { mutableStateMapOf<ChatMessage, CitedAnswerVerifier.Result>() }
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
    val approvals = remember { SessionToolApproval(toolLookup = { org.ecangi.agent.iaaa.documents.DocumentsModule.approvalPreview(it) }, describeForget = { args -> forgetPreview(memory, args) }) }
    val pending by approvals.pending.collectAsState()
    val ttsManager = remember(context) { TtsManager(context) }
    DisposableEffect(ttsManager) { onDispose { stopController.stopAll(); ttsManager.shutdown() } }
    var temporaryId by remember { mutableStateOf<String?>(null) }
    var followUps by remember { mutableStateOf(emptyList<String>()) }
    fun openChat(id: String, msgs: List<ChatMessage>) {  // new chat, temporary chat or one from the history
        stopController.stopAll(); TemporaryChat.clear(context); currentSessionId = id; messages = msgs; sourceLines.clear(); citedAnswers.clear()
        input = ""; selectedAttachment = null; failedSend = null; error = ""; followUps = emptyList()
    }
    fun upsertMessages(next: List<ChatMessage>, publish: Boolean = true): List<ChatSession> {
        if (publish) messages = next
        if (!TemporaryChat.saved(currentSessionId, temporaryId)) return sessions  // never written to the history
        val session = sessions.firstOrNull { it.id == currentSessionId }?.copy(messages = next, updatedAt = System.currentTimeMillis())
            ?: ChatSession(currentSessionId, ChatHistoryManager.titleFor(next), next, System.currentTimeMillis())
        return ChatHistoryManager.upsert(sessions, session).also { if (publish) sessions = it }
    }
    val export = rememberExport(context) { error = it }
    org.ecangi.agent.cleanv2.components.MissedRemindersDialog()   // kept until he says he has seen them
    LaunchedEffect(Unit) { IncomingShare.shares.collect { share ->  // "Share → Eagle" from another app
        share ?: return@collect; IncomingShare.taken()
        share.text?.let { input = ContinuousRecognizer.append(input, it) }
        share.file?.let { uri -> withContext(Dispatchers.IO) { FilePickerHelper.copyUriToDocuments(context, uri) }.let { if (it != null) selectedAttachment = it else error = "تعذّر استلام الملف" } } } }
    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) scope.launch {
            val name = withContext(Dispatchers.IO) {
                FilePickerHelper.copyUriToDocuments(context, uri)
            }
            if (name != null) selectedAttachment = name
            else error = "File import failed"
        }
    }
    val talk = remember(ttsManager) { VoiceConversation(context, scope, stopController, ttsManager) }
    val voiceState by talk.state.collectAsState()
    fun sendMessage(retry: SendPlan.Failed? = null, turn: VoiceTurnState.Turn? = null, voiceText: String? = null) {
        if (busy) return
        val plan = if (retry != null) SendPlan.retry(messages, retry)
            else SendPlan.fresh(messages, voiceText ?: input, selectedAttachment.takeIf { turn == null }) ?: return
        val prompt = plan.prompt
        val previous = plan.previous
        val attachment = plan.attachment
        if (retry == null && turn == null) { selectedAttachment = null; input = "" }
        failedSend = null
        error = ""
        followUps = emptyList()
        busy = true
        val sessionId = currentSessionId
        val firstSnapshot = upsertMessages(plan.messages)
        val voiceStyle = turn?.let { VoiceResponse.Preference(VoiceSettings.language(context), VoiceSettings.answer(context)) }
        runningJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                var qualification: String? = null
                var contradicted: String? = null
                var approvalBreak = false
                val voiceAudit = turn?.let { VoiceApprovalAudit(context, approvals, prompt) }
                val firstSaved = withContext(Dispatchers.IO) { ChatHistoryManager.saveSessions(context, firstSnapshot) }
                if (retry?.researchSaved == true && !firstSaved) throw ResearchPaused(true)
                val assistant = org.ecangi.agent.iaaa.screen.EnableService.reply(prompt, voice = turn != null, channel = "chat-voice-${turn?.session}")?.let { ChatMessage("assistant", it) } ?: run {
                var attachmentText = ""
                val response = withContext(Dispatchers.IO + org.ecangi.agent.iaaa.tools.PdfOcrRequest.Budget() + ResearchTurnIdentity.of(sessionId, plan, temporaryId == sessionId || turn != null || !firstSaved, requireExisting = retry?.researchSaved == true) + (voiceStyle ?: kotlin.coroutines.EmptyCoroutineContext) + if (temporaryId == sessionId) TemporaryChat else kotlin.coroutines.EmptyCoroutineContext) {
                    ChatTurn.run(context, memory, voiceAudit ?: approvals, FilePickerHelper.preparePrompt(context, prompt, attachment) { attachmentText = it }, previous)
                }
                approvalBreak = voiceAudit?.detect(response.toolResults) == true
                val reply = withContext(Dispatchers.Default) {
                    ChatTurn.reply(response, sourceFlow, { code -> context.getString(R.string.answer_failed, code) }, question = prompt, attachmentText = attachmentText) { coroutineContext.ensureActive() }
                }
                check(currentSessionId == sessionId) { "Session changed during request" }
                reply.lines?.let { sourceLines[reply.message] = it }
                reply.cited?.let { citedAnswers[reply.message] = it }
                if (turn != null) {
                    qualification = VoiceResponse.qualification(reply, voiceStyle?.language ?: VoiceSettings.Language.LEBANESE)
                    contradicted = ActionHonesty.verifiedSpeech(reply.message.content, ToolLimitEnding.languageOf(prompt))
                    if (qualification != null || contradicted != null) VoiceDiagnostics.report(context, VoiceDiagnostics.Event.SPEECH_MISMATCH)
                }
                reply.message }
                ensureLive(); val next = SendPlan.withReplyAtOrigin(messages, plan.user, assistant, retry?.researchSaved == true); val finalSnapshot = upsertMessages(next, publish = false)
                val published = if (temporaryId == sessionId) ResearchChatDelivery.Outcome.DELIVERED else withContext(Dispatchers.IO) { ResearchChatDelivery.publish(context, finalSnapshot, sessionId, plan, assistant, turn != null) }
                if (published != ResearchChatDelivery.Outcome.DELIVERED) { if (published == ResearchChatDelivery.Outcome.RESUME) throw ResearchPaused(true) else throw TurnDeliveryFailed() }
                ensureLive(); check(currentSessionId == sessionId); messages = next; sessions = finalSnapshot
                if (turn != null && voiceStyle != null) talk.answered(turn, VoiceResponse.prepare(assistant.content, voiceStyle.language,
                    voiceStyle.answer == VoiceSettings.Answer.FULL, qualification, contradicted, approvalBreak || approvals.pending.value != null))
                if (turn == null) scope.launch { withContext(Dispatchers.IO) { ChatSuggestions.suggest(ModelProviderFactory.create(context), prompt, assistant.content) }
                    .let { if (currentSessionId == sessionId && messages.lastOrNull() == assistant && !busy) followUps = it } }
                    .also { job -> stopController.register("suggest") { job.cancel() } }
            } catch (e: CancellationException) {
                if (turn == null && currentSessionId == sessionId) failedSend = SendPlan.Failed(plan.user, attachment, researchSaved = retry?.researchSaved == true)
                if (turn == null) error = "تم إيقاف الطلب"
                throw e
            } catch (e: Exception) {
                turn?.let { talk.fail(it, ChatErrorText.forError(e, prompt)) }
                if (turn == null && currentSessionId == sessionId) failedSend = if (e is TurnDeliveryFailed || e is ResearchPaused && !e.canResume) null else SendPlan.Failed(plan.user, attachment, researchSaved = e is ResearchPaused)
                error = if (e is TurnDeliveryFailed) "لم أتحقق من حفظ الرد. تحقّق من نتيجة أي إجراء قبل إعادته." else if (e is ResearchPaused) (if (e.canResume) SendPlan.researchPausedLabel(prompt) else "لم يكتمل البحث ولم يُعرض تقرير غير متحقق.") else ChatErrorText.forError(e, prompt)
            } finally {
                stopController.remove("chat")
                runningJob = null
                busy = false
            }
        }
        stopController.register("chat") { runningJob?.cancel() }
        runningJob?.let { job -> turn?.let { talk.track(it, job) } }
    }
    val voice = rememberChatVoiceControls(currentSessionId, busy, talk, stopController,
        { input = ContinuousRecognizer.append(input, it) }, { error = it }) { turn, text -> sendMessage(turn = turn, voiceText = text) }
    (voiceState as? VoiceTurnState.State.Active)?.let { active ->
        val caption by talk.transcript.collectAsState()
        val recognition by talk.recognitionLocale.collectAsState()
        val locale by talk.voiceLocale.collectAsState()
        VoiceConversationPanel(active.phase, active.problem, caption, recognition, locale, talk::muteOrResume, talk::end, talk::interruptManually)
    }
    if (voiceState == VoiceTurnState.State.Idle) {
    LaunchedEffect(currentSessionId, messages.size, busy) {
        val total = messages.size + if (busy) 1 else 0; val session = currentSessionId; val snapshot = messages
        if (!busy && temporaryId != session) withContext(Dispatchers.IO) { pendingResearchRetry(context.filesDir, session, snapshot, false) }?.let { if (!busy && currentSessionId == session && it.message in messages && failedSend?.researchSaved != false) failedSend = it }
        if (total > 0) scroll.animateScrollToItem(total - 1)
    }
    Scaffold(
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
                LiveStatusLine()
                OutputFilesRow(context, export) { error = it }
                BackgroundTaskInputs(
                    input = input, onInputChange = { input = it }, busy = busy,
                    onSend = { voice.finishDictation(); sendMessage() }, onNormalStop = { stopChat(stopController, busy) { error = it } },
                    auxiliaryBusy = speaking, listening = voice.dictating,
                    onAttach = { fileLauncher.launch("*/*") }, attachment = selectedAttachment, onRemoveAttachment = { selectedAttachment = null },
                    onVoice = voice.dictation, onError = { error = it }, onTalk = if (org.ecangi.agent.BuildConfig.DEBUG && !voice.dictating) ({ openGeminiLive(context) }) else null)
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (messages.isEmpty() && !busy) ChatEmptyState()
            else LazyColumn(
                state = scroll,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                items(messages) { msg ->
                    ChatMessageItem(msg, onSpeak = { spoken ->
                        voice.finishDictation()
                        ttsManager.stop(); VoiceAudioLease.release(ttsManager)
                        if (!VoiceAudioLease.acquire(ttsManager)) return@ChatMessageItem
                        speaking = true
                        stopController.register("tts") { ttsManager.stop(); speaking = false; VoiceAudioLease.release(ttsManager) }
                        val lang = ToolLimitEnding.languageOf(messages.lastOrNull { it.role == "user" }?.content ?: spoken)
                        VoiceAudioLease.whenReady(ttsManager) {
                            ttsManager.speak(spoken) { failed ->
                                speaking = false; stopController.remove("tts"); VoiceAudioLease.release(ttsManager)
                                if (failed) error = readAloudError(lang)
                            }
                        }
                    },
                        sourceLines = if (msg.role == "assistant") sourceLines[msg] else null,
                        cited = if (msg.role == "assistant") citedAnswers[msg] else null,
                        researchRetry = failedSend?.takeIf { it.message == msg }?.researchSaved == true,
                        onRetry = failedSend?.takeIf { it.message == msg && !busy }?.let { f -> { sendMessage(f) } },
                        onRegenerate = SendPlan.regenerate(messages)?.takeIf { msg == messages.lastOrNull() && !busy }?.let { f -> { sendMessage(f) } },
                        onEdit = if (msg.role == "user" && !busy) { { input = msg.content; selectedAttachment = msg.attachment } } else null)
                }
                if (!busy) item { FollowUpChips(followUps) { input = it; followUps = emptyList() } }  // he reads it and presses Send himself
                if (busy) item { Text("Thinking...", color = MaterialTheme.colorScheme.primary) }
            }
        }
    }
    if (showHistory) HistoryDialog(
        sessions = sessions, onChanged = { sessions = it },
        onSelect = { chosen ->
            if (!busy) { openChat(chosen.id, chosen.messages); showHistory = false }
        },
        onDismiss = { showHistory = false }
    )
    }
    pending?.let { request ->
        ToolApprovalDialog(request, { id, allowed -> approvals.decide(id, allowed) },
            onStop = { stopChat(stopController, busy) { error = it } })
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
