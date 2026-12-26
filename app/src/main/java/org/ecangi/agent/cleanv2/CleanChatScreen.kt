package org.ecangi.agent.cleanv2
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.promises.CommitmentOpen
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.ecangi.agent.iaaa.live.LiveExecutionJournal
import org.ecangi.agent.cleanv2.components.*
import org.ecangi.agent.iaaa.*
import org.ecangi.agent.iaaa.tools.*
import org.ecangi.agent.iaaa.predictive.PredictiveReviewRequest
import org.ecangi.agent.iaaa.predictive.predictiveNotificationDestination
import java.io.File
import java.util.UUID
class CleanChatActivity : ComponentActivity() {
    private val predictiveReview = PredictiveReviewRequest()
    private val unlock = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == RESULT_OK) {
            AppLock.awaySince = System.currentTimeMillis() + AppLock.GRACE_MS
            window.decorView.alpha = 1f; predictiveReview.lockChanged(locked = false)
        } else { AppLock.awaySince = null; finish() }
    }
    override fun onStart() {  // Optional lock (Settings): the phone's fingerprint / PIN on opening or after a minute away.
        super.onStart()
        val on = AppLock.enabled(this)
        if (on) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE) else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        val locked = AppLock.shouldLock(on, AppLock.phoneSecure(this), AppLock.awaySince, System.currentTimeMillis())
        predictiveReview.lockChanged(locked)
        if (AppLock.awaySince != AppLock.PROMPTING && locked)
            AppLock.intent(this)?.let { AppLock.awaySince = AppLock.PROMPTING; window.decorView.alpha = 0f; unlock.launch(it) }
    }
    override fun onStop() {
        predictiveReview.lockChanged(locked = true); super.onStop()
        if (!isChangingConfigurations && AppLock.awaySince != AppLock.PROMPTING)
            AppLock.awaySince = System.currentTimeMillis()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(applicationContext) }; org.ecangi.agent.iaaa.deepmemory.DeviceKey.init(this)  // storage fails closed from here on
        org.ecangi.agent.iaaa.diag.Diagnostics.install(this); org.ecangi.agent.iaaa.diag.DiagnosticsWorker.schedule(this); org.ecangi.agent.iaaa.cognitive.Proactive.schedule(this)   // Phase 5A; morning note
        Thread { org.ecangi.agent.iaaa.schedule.ScheduledWorker.planAll(applicationContext) }.start()  // reminders re-planned on every open
        if (savedInstanceState == null) { IncomingShare.accept(intent); openedFrom(this, intent) }
        predictiveReview.launched(savedInstanceState?.getBoolean(PredictiveReviewRequest.STATE_KEY), intent.action)
        setContent { EagleVisualTheme {
            CleanChatScreen(); if (predictiveReview.unlocked) noticePlaces()
            // Keep the notification review in the existing locked host; no separate unlocked activity.
            if (predictiveReview.open) predictiveNotificationDestination { predictiveReview.close() }
        } }
    }
    override fun onNewIntent(intent: android.content.Intent) {
        // The review request is saved separately; keep the original launch intent identity.
        super.onNewIntent(intent); IncomingShare.accept(intent); openedFrom(this, intent)
        predictiveReview.arrived(intent.action)
    }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState); outState.putBoolean(PredictiveReviewRequest.STATE_KEY, predictiveReview.requested)
    }
}
@Composable
fun CleanChatScreen() {
    val uiContext = LocalContext.current; val context = uiContext.applicationContext
    val scope = rememberCoroutineScope(); val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val initialSessions = remember(context) { ChatHistoryManager.loadSessions(context) }
    var sessions by remember(context) { mutableStateOf(initialSessions) }
    var currentSessionId by rememberSaveable { mutableStateOf(UUID.randomUUID().toString()) }
    var temporaryId by rememberSaveable { mutableStateOf<String?>(null) }
    val startup = remember(context) { ChatHistoryManager.resumeSession(initialSessions, currentSessionId, temporaryId)
        ?.also { currentSessionId = it.id } }
    var messages by remember(context) { mutableStateOf(startup?.messages ?: emptyList<ChatMessage>()) }
    var branches by remember(context) { mutableStateOf(startup?.branches.orEmpty()) }; var editing by rememberSaveable { mutableStateOf<Long?>(null) }
    var newProject by rememberSaveable { mutableStateOf("") }; var findWords by remember { mutableStateOf("") }
    val versions = remember { mutableStateMapOf<Long, Int>() }; val shownMessages = AnswerVersions.shown(messages, versions)
    val drafts = remember(context) { ChatDrafts(context) }; var input by rememberSaveable { mutableStateOf(drafts.of(currentSessionId)) }
    var attached by remember { mutableStateOf(emptyList<String>()) }; var newlyAttached by remember { mutableStateOf(false) }
    var failedSend by remember { mutableStateOf(SendPlan.interrupted(messages)) }
    var busy by remember { mutableStateOf(false) }; var draftText by remember { mutableStateOf("") }
    var runningJob by remember { mutableStateOf<Job?>(null) }
    var liveJournal by remember(currentSessionId) { mutableStateOf<LiveExecutionJournal?>(null) }
    val stopController = remember { StopController() }
    val sourceFlow = remember { AnswerSourceFlow() }
    val sourceLines = remember { mutableStateMapOf<ChatMessage, List<AnswerSourceFlow.Line>>() }
    val citedAnswers = remember { mutableStateMapOf<ChatMessage, CitedAnswerVerifier.Result>() }
    // A damaged data file found while loading is reported once, never hidden.
    var error by remember { mutableStateOf((StorageRecovery.takeNotes() + listOfNotNull(failedSend?.let { SendPlan.interruptedNotice(it.message.content) })).joinToString(" ")) }
    var showSettings by remember { mutableStateOf(false) }; var showWhatsApp by remember { mutableStateOf(false) }
    var showMemory by remember { mutableStateOf(false) }; var showHistory by remember { mutableStateOf(false) }
    var showPromises by remember { mutableStateOf(false) }; val promisesState = rememberSaveableStateHolder()
    LaunchedEffect(Unit) {
        CommitmentOpen.requests.collect { if (it) { CommitmentOpen.taken(); showPromises = true } } }
    var keyDraft by remember { mutableStateOf("") }; var keyPresent by remember { mutableStateOf(false) }
    var settingsError by remember { mutableStateOf("") }
    val keyStore = remember(context) { GroqKeyStore(context, "deepseek") }
    val memory = remember(context) { MemoryProvider.getOrInit {
        File(context.filesDir, "sovereign_memory.json") } }
    val approvals = remember { SessionToolApproval({
        org.ecangi.agent.iaaa.whatsapp.WhatsAppActions.preview(it, uiContext.getString(R.string.wa_project_preview))
            ?: AppPreviews.of(it, context)
    }) { args -> forgetPreview(memory, args) } }
    val pending by approvals.pending.collectAsState(Dispatchers.Main.immediate)   // set by workers, drawn here
    DisposableEffect(Unit) { onDispose { stopController.stopAll(); TemporaryChat.clear(context) } }
    var followUps by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(input, currentSessionId) { delay(ChatDrafts.REST_MS); if (TemporaryChat.saved(currentSessionId, temporaryId)) withContext(Dispatchers.IO) { drafts.keep(currentSessionId, input) } }
    fun openChat(id: String, msgs: List<ChatMessage>, aside: List<ChatBranch> = emptyList(), project: String = "", words: String = "") {  // new chat, temporary chat or one from the history
        if (TemporaryChat.saved(currentSessionId, temporaryId)) drafts.keep(currentSessionId, input)
        stopController.stopAll(); TemporaryChat.clear(context); currentSessionId = id; messages = msgs; versions.clear(); sourceLines.clear(); citedAnswers.clear()
        branches = aside; editing = null; newProject = project; findWords = words
        input = drafts.of(id); attached = emptyList(); failedSend = SendPlan.interrupted(msgs); error = failedSend?.let { SendPlan.interruptedNotice(it.message.content) }.orEmpty(); followUps = emptyList()
    }
    fun upsertMessages(next: List<ChatMessage>): List<ChatSession> {
        messages = next
        if (!TemporaryChat.saved(currentSessionId, temporaryId)) return sessions  // never written to the history
        val session = sessions.firstOrNull { it.id == currentSessionId }?.copy(messages = next, branches = branches, updatedAt = System.currentTimeMillis())
            ?: ChatSession(currentSessionId, ChatHistoryManager.titleFor(next), next, System.currentTimeMillis(), project = newProject, branches = branches)
        sessions = ChatHistoryManager.upsert(sessions, session)
        return sessions
    }
    fun project() = sessions.firstOrNull { it.id == currentSessionId }?.project ?: newProject
    fun showVersion(key: Long, number: Int) {  // another version of a message he edited, with the answers it had
        if (busy) return
        val now = ChatBranches.show(ChatBranches.Thread(messages, branches), key, number)
        branches = now.branches; versions.clear(); followUps = emptyList(); failedSend = SendPlan.interrupted(now.messages); editing = null
        val all = upsertMessages(now.messages)
        if (TemporaryChat.saved(currentSessionId, temporaryId)) { val chat = all.first { it.id == currentSessionId }
            scope.launch(Dispatchers.IO) { ChatHistoryManager.saveSessions(context, all); ChatDeletion.forgetDerived(context, chat) } }
    }
    val export = rememberExport(context) { error = it }
    org.ecangi.agent.cleanv2.components.MissedRemindersDialog()   // kept until he says he has seen them
    LaunchedEffect(Unit) { IncomingShare.shares.collect { share ->  // "Share → Eagle" from another app
        share ?: return@collect; IncomingShare.taken()
        share.text?.let { input = if (input.isBlank()) it else input.trimEnd() + " " + it }
        share.file?.let { uri -> val target = currentSessionId; if (!TemporaryChat.saved(target, temporaryId)) { error = TemporaryChat.ATTACHMENTS_UNAVAILABLE; return@collect }; withContext(Dispatchers.IO) { FilePickerHelper.copyUriToDocuments(context, uri) }.let { if (target == currentSessionId) { if (it != null) { attached = AttachedFiles.add(attached, listOf(it)); newlyAttached = true } else error = tr("تعذّر استلام الملف") } } } } }
    val startCamera = rememberCameraStarter(allowed = { TemporaryChat.saved(currentSessionId, temporaryId) },
        onPhoto = { attached = AttachedFiles.add(attached, listOf(it)); newlyAttached = true }, onError = { error = it })
    val intake = remember { IntakeState() }
    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { uris ->
        if (uris.isNotEmpty() && TemporaryChat.saved(currentSessionId, temporaryId)) scope.launch {
            val target = currentSessionId; val (names, problem) = intake.receive(context, uris)
            if (target != currentSessionId) return@launch
            if (names.isNotEmpty()) { attached = AttachedFiles.add(attached, names); newlyAttached = true }
            error = problem
        }
    }
    fun sendMessage(retry: SendPlan.Failed? = null) {
        if (busy) return
        val from = ChatBranches.indexOf(messages, editing.takeIf { retry == null })   // the message he edited, if any
        val before = if (from == null) messages else messages.take(from)
        val plan = if (retry != null) SendPlan.retry(messages, retry)
            else SendPlan.fresh(before, input, attached) ?: return
        val prompt = plan.prompt; val previous = if (retry != null) plan.previous else ChatFiles.recent(AnswerVersions.context(before, versions))
        if (from != null) { branches = ChatBranches.edited(ChatBranches.Thread(messages, branches), from, plan.user).branches; versions.clear() }
        editing = null; findWords = ""
        if (retry != null) versions.clear()
        val attachment = plan.attachment; val attachedThisSend = retry == null && newlyAttached && attachment != null
        if (retry == null) { attached = emptyList(); input = "" }
        failedSend = null; error = ""; followUps = emptyList()
        busy = true
        val sessionId = currentSessionId; val temporary = !TemporaryChat.saved(sessionId, temporaryId)
        val journal = LiveExecutionJournal(UUID.randomUUID().toString()); liveJournal = journal
        runningJob = scope.launch(start = CoroutineStart.LAZY) {
            var answered = false; val stream = org.ecangi.agent.iaaa.stream.ReplyStream(sink = { draftText = it })
            fun keepUnfinished() = InterruptedAnswer.of(stream.unfinished(), prompt)?.let { part -> draftText = ""   // what was written stays (STR-07)
                val all = upsertMessages(messages + part); if (!temporary) scope.launch(Dispatchers.IO) { ChatHistoryManager.saveSessions(context, all) } }
            try {
                val firstSnapshot = upsertMessages(plan.messages)
                withContext(Dispatchers.IO) {
                    org.ecangi.agent.iaaa.screen.ScreenPolicy.attach(context); if (!temporary) ChatHistoryManager.saveSessions(context, firstSnapshot)
                    if (from != null && !temporary) ChatDeletion.forgetDerived(context, firstSnapshot.first { it.id == sessionId })
                }
                // «فعّل الخدمة» is answered by Eagle itself: only the owner's direct order lifts Stop.
                val assistant = (if (temporary) null else org.ecangi.agent.iaaa.screen.EnableService.reply(prompt))?.let { ChatMessage("assistant", it) } ?: run {
                val reply = org.ecangi.agent.iaaa.cite.AssessmentTurns.owned { turn ->   // C5: verdicts owned run..reply
                val response = withContext(Dispatchers.IO + journal + stream + org.ecangi.agent.iaaa.tools.PdfOcrRequest.Budget() + org.ecangi.agent.iaaa.deepmemory.ChatProject(project()) + if (temporary) TemporaryChat else kotlin.coroutines.EmptyCoroutineContext) {
                    ChatTurn.run(context, memory, approvals, prompt, previous, turn) { if (temporary) prompt else AttachedFiles.prompt(prompt, plan.user.attachments, { FilePickerHelper.preparePictures(context, prompt, it, attachedThisSend) }) { file -> FilePickerHelper.preparePrompt(context, prompt, file, attachedThisSend) } }
                }
                withContext(Dispatchers.Default) { ChatTurn.reply(response, sourceFlow, { code -> context.getString(R.string.answer_failed, code) }, question = prompt) { coroutineContext.ensureActive() } } }
                check(currentSessionId == sessionId) { "Session changed during request" }
                reply.lines?.let { sourceLines[reply.message] = it }
                reply.cited?.let { citedAnswers[reply.message] = it }
                reply.message }
                coroutineContext.ensureActive(); check(currentSessionId == sessionId) { "Session changed during request" }
                check(assistant.content.isNotBlank() || assistant.outputs.isNotEmpty()) { "Empty response" }
                stream.close(); draftText = ""   // never the draft and the answer together (STR-08)
                val finalSnapshot = upsertMessages(messages + assistant); answered = true
                if (!temporary && !withContext(Dispatchers.IO) { ChatHistoryManager.saveSessions(context, finalSnapshot) }) error = tr("تعذّر حفظ المحادثة على الهاتف.")
                if (!temporary) scope.launch { withContext(Dispatchers.IO) { org.ecangi.agent.iaaa.screen.ScreenPolicy.stoppable { ChatSuggestions.suggest(ModelProviderFactory.create(context), prompt, assistant.content) } }
                    .let { if (currentSessionId == sessionId && messages.lastOrNull() == assistant && !busy) followUps = it } }
                    .also { job -> stopController.register("suggest") { job.cancel() } }
            } catch (e: CancellationException) {
                stream.close(); if (currentSessionId == sessionId) { if (!answered) { failedSend = SendPlan.Failed(plan.user, attachment, interrupted = true); keepUnfinished() }
                    error = StopNotice.forStop(org.ecangi.agent.iaaa.screen.ScreenPolicy.stopped.get(), prompt) }
            } catch (e: Exception) {
                stream.close(); if (currentSessionId == sessionId) { if (!answered) { failedSend = SendPlan.Failed(plan.user, attachment, interrupted = true); keepUnfinished() }; error = ChatErrorText.forError(e, prompt) }
            } finally {
                try { journal.endObservation() } finally { stopController.remove("chat"); runningJob = null; busy = false; draftText = "" }
            }
        }
        stopController.register("chat") { runningJob?.cancel() }; runningJob?.start()
    }
    val showHome = messages.isEmpty() && !busy
    val drawer = rememberDrawerState(DrawerValue.Closed); var tasksRequest by remember { mutableIntStateOf(0) }; var longTasksRequest by remember { mutableIntStateOf(0) }
    val openSettings = { settingsError = if (keyStore.unavailable) KeyStatusText.CLOSED else ""; keyDraft = ""
        keyPresent = try { keyStore.read().isNotBlank() } catch (_: Exception) { settingsError = "Secure storage unavailable"; false }
        showSettings = true }
    ModalNavigationDrawer(drawerState = drawer, drawerContent = {
        EagleDrawerContent(temporaryId == currentSessionId, onEntry = { entry -> scope.launch { drawer.close() }; when (entry) {
            DrawerEntry.CHATS -> if (!busy) showHistory = true
            DrawerEntry.TEMPORARY -> if (!busy) UUID.randomUUID().toString().let { temporaryId = it; openChat(it, emptyList()) }
            DrawerEntry.MEMORY -> showMemory = true
            DrawerEntry.PROMISES -> if (!busy && temporaryId != currentSessionId) showPromises = true
            DrawerEntry.BACKGROUND_TASKS -> tasksRequest++
            DrawerEntry.LONG_TASKS -> longTasksRequest++
            DrawerEntry.SETTINGS -> openSettings()
        }; Unit }) {
            OutputFilesRow(context, export) { error = it }
            PhotoWorkspacePanel(approvalDialogOpen = pending != null, entryTag = "eagle-photo-workspace-drawer")
            if (!busy && temporaryId != currentSessionId && pending == null) {
                androidx.compose.material3.TextButton(onClick = { scope.launch { drawer.close() }; showWhatsApp = true }) {
                    Text(androidx.compose.ui.res.stringResource(R.string.wa_title))
                }
            }
        }
    }) {
    Scaffold(containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = { ChatTopBar(onOpenMenu = { scope.launch { drawer.open() } }, onNewChat = { if (!busy) openChat(UUID.randomUUID().toString(), emptyList()) }, busy = busy) },
        bottomBar = {
            Column {
                if (busy) turnActivity(liveJournal, writing = draftText.isNotBlank())
                if (error.isNotBlank()) Text(error,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 12.dp).semantics { liveRegion = LiveRegionMode.Polite })
                ServiceStoppedBar(); notificationBar(busy); intakeBar(intake)
                if (temporaryId == currentSessionId) Text(TemporaryChat.BANNER, Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.tertiary)
                else projectBar(project())
                editingBar(editing != null) { editing = null; input = ""; attached = emptyList() }
                BackgroundTaskInputs(tasksRequest = tasksRequest, longTasksRequest = longTasksRequest,
                    input = input, onInputChange = { input = it }, busy = busy,
                    onSend = { keyboard?.hide(); sendMessage() }, onNormalStop = { stopController.stopAll() },
                    onAttach = { if (TemporaryChat.saved(currentSessionId, temporaryId)) fileLauncher.launch("*/*") else error = TemporaryChat.ATTACHMENTS_UNAVAILABLE }, attachments = attached, onRemoveAttachment = { gone -> attached = attached - gone }, onCamera = startCamera,
                    onError = { error = it }, approvalDialogOpen = pending != null, showLongTaskEntry = false)
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            liveJournal?.let { journal ->
                val events by journal.events.collectAsState(Dispatchers.Main.immediate)
                LiveWorkspacePanel(events, approvalDialogOpen = pending != null)
            }
            ChatThreadNavigation(currentSessionId, shownMessages, busy, modifier = Modifier.weight(1f), approvalDialogOpen = pending != null, find = findWords,
                draft = draftText.takeIf { busy },
                accessory = { if (!showHome) ApprovedAvatarPortrait(listening = false, portraitSize = 42.dp, canSwitch = false) },
                emptyContent = { ChatEmptyState({ input = it }, pending != null, showSavedTasks = TemporaryChat.saved(currentSessionId, temporaryId)) { tile ->
                    PhotoWorkspacePanel(tile, approvalDialogOpen = pending != null, asTile = true)
                } }, footer = {
                    if (!busy) {
                        org.ecangi.agent.cleanv2.components.ComposioConnectCard(liveJournal, inChat = true)
                        FollowUpChips(followUps) { input = it; followUps = emptyList() }
                    }
                }
            ) { msg -> CompositionLocalProvider(LocalMessageBox provides { words -> input = words },
                LocalVersionSteps provides (AnswerVersions.place(messages, msg)?.let { place -> VersionSteps(place) { versions[place.first] = it } }
                    ?: ChatBranches.place(ChatBranches.Thread(messages, branches), msg)?.takeIf { !busy }?.let { place -> VersionSteps(place, edits = true) { showVersion(place.first, it) } })) {
                ChatMessageItem(msg,
                    sourceLines = if (msg.role == "assistant") sourceLines[msg] else null,
                    cited = if (msg.role == "assistant") citedAnswers[msg] else null,
                    onRetry = failedSend?.takeIf { it.message == msg && !busy }?.let { f -> { sendMessage(f) } }, retryStatus = failedSend?.takeIf { it.message == msg && it.interrupted }?.let { SendPlan.interruptedLabel(msg.content) },
                    onRegenerate = SendPlan.regenerate(messages)?.takeIf { msg == shownMessages.lastOrNull() && !busy }?.let { f -> { sendMessage(f) } },
                    onEdit = if (msg.role == "user" && !busy) { { editing = msg.timestamp; input = msg.content; attached = msg.attachments; newlyAttached = false } } else null, temporary = temporaryId == currentSessionId)
            } }
        }
    } }
    if (showHistory) HistoryDialog(
        sessions = sessions, activeRequest = currentSessionId.takeIf { busy }, onChanged = { (sessions - it.toSet()).filter { old -> it.none { chat -> chat.id == old.id } }.forEach { old -> drafts.keep(old.id, "") }
            sessions = it; if (it.any { chat -> chat.id == currentSessionId && chat.trashed }) openChat(UUID.randomUUID().toString(), emptyList()) },
        onNewInProject = { name -> if (!busy) { openChat(UUID.randomUUID().toString(), emptyList(), project = name); showHistory = false } },
        onSelect = { chosen, words ->
            if (!busy) { openChat(chosen.id, chosen.messages, chosen.branches, words = words); showHistory = false }
        },
        onDismiss = { showHistory = false }
    )
    if (showPromises) promisesState.SaveableStateProvider("promises-screen") {
        promisesScreen(approvals, onClose = { showPromises = false })
    }
    if (showWhatsApp) org.ecangi.agent.cleanv2.components.WhatsAppBusinessDialog(uiContext, approvals, stopController, memory) {
        showWhatsApp = false
    }
    pending?.let { request -> key(request.id) {
        ToolApprovalDialog(request, { id, allowed -> approvals.decide(id, allowed) }, secure = showWhatsApp,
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
