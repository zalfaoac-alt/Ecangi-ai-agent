package org.ecangi.agent.cleanv2
import androidx.activity.compose.rememberLauncherForActivityResult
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
import org.ecangi.agent.cleanv2.voice.DictatedWords
import org.ecangi.agent.cleanv2.voice.TalkChat
import org.ecangi.agent.cleanv2.voice.TalkTurn
import org.ecangi.agent.cleanv2.voice.VoiceSettings
import org.ecangi.agent.cleanv2.voice.talkPanel
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.promises.CommitmentOpen
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier
import org.ecangi.agent.iaaa.live.LiveExecutionJournal
import org.ecangi.agent.cleanv2.components.*
import org.ecangi.agent.iaaa.*
import org.ecangi.agent.iaaa.tools.*
import java.io.File
import java.util.UUID
@Composable
internal fun CleanChatScreen(initialSessions: List<ChatSession>) {
    val uiContext = LocalContext.current; val context = uiContext.applicationContext
    val scope = rememberMainScope(); val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    var sessions by remember(context) { mutableStateOf(initialSessions) }
    var currentSessionId by rememberSaveable { mutableStateOf(UUID.randomUUID().toString()) }
    var temporaryId by rememberSaveable { mutableStateOf<String?>(null) }
    val startup = remember(context) { ChatHistoryManager.resumeSession(initialSessions, currentSessionId, temporaryId)
        ?.also { currentSessionId = it.id } }
    var messages by remember(context) { mutableStateOf(startup?.messages ?: emptyList<ChatMessage>()) }
    var branches by remember(context) { mutableStateOf(startup?.branches.orEmpty()) }
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }
    var newProject by rememberSaveable { mutableStateOf("") }; var findWords by remember { mutableStateOf("") }
    val versions = remember { mutableStateMapOf<Long, Int>() }
    val shownMessages = AnswerVersions.shown(messages, versions)
    val drafts = remember(context) { ChatDrafts(context) }; var input by rememberSaveable(
        stateSaver = DictatedWords.box()) { mutableStateOf(drafts.of(currentSessionId)) }
    var attached by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var newlyAttached by rememberSaveable { mutableStateOf(false) }
    var failedSend by remember { mutableStateOf(SendPlan.interrupted(messages)) }
    var busy by remember { mutableStateOf(false) }; var draftText by remember { mutableStateOf("") }
    var runningJob by remember { mutableStateOf<Job?>(null) }
    var liveJournal by remember(currentSessionId) { mutableStateOf<LiveExecutionJournal?>(null) }
    val stopController = remember { StopController() }
    val sourceFlow = remember { AnswerSourceFlow() }
    val sourceLines = remember { mutableStateMapOf<ChatMessage, List<AnswerSourceFlow.Line>>() }
    val citedAnswers = remember { mutableStateMapOf<ChatMessage, CitedAnswerVerifier.Result>() }
    // A damaged data file found while loading is reported once, never hidden.
    var error by remember { mutableStateOf((StorageRecovery.takeNotes() + listOfNotNull(
        failedSend?.let { SendPlan.interruptedNotice(it.message.content) })).joinToString(" ")) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showWhatsApp by remember { mutableStateOf(false) }
    var showMemory by rememberSaveable { mutableStateOf(false) }
    var showHistory by rememberSaveable { mutableStateOf(false) }
    var showPromises by rememberSaveable { mutableStateOf(false) }; val promisesState = rememberSaveableStateHolder()
    LaunchedEffect(Unit) {
        CommitmentOpen.requests.collect { if (it) { CommitmentOpen.taken(); showPromises = true } } }
    val memory = remember(context) { MemoryProvider.getOrInit {
        File(context.filesDir, "sovereign_memory.json") } }
    val approvals = remember { SessionToolApproval({
        org.ecangi.agent.iaaa.whatsapp.WhatsAppActions.preview(it, uiContext.getString(R.string.wa_project_preview))
            ?: AppPreviews.of(it, context)
    }) { args -> forgetPreview(memory, args) } }
    val pending by approvals.pending.collectAsState(Dispatchers.Main.immediate)   // set by workers, drawn here
    DisposableEffect(Unit) { onDispose { stopController.stopAll(); TemporaryChat.clear(context) } }
    var followUps by remember { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(input, currentSessionId, VoiceSettings.draftRule) { delay(ChatDrafts.REST_MS)
        if (TemporaryChat.saved(currentSessionId, temporaryId)) if (
        !offMain { drafts.keep(currentSessionId, input) }) error = tr(
        "لم تُحفظ كلماتك غير المرسلة على الهاتف. لا تغلق Eagle قبل إرسالها أو نسخها.") }
    val intake = remember { IntakeState() }
    fun letGo(names: List<String>) { val chats = sessions; if (names.isNotEmpty()) scope.launch(Dispatchers.IO) {
        names.forEach { IntakeState.discard(context, it, chats) } } }
    // new chat, temporary chat or one from the history
    fun openChat(id: String, msgs: List<ChatMessage>, aside: List<ChatBranch> = emptyList(), project: String = "",
        words: String = "") {
        if (TemporaryChat.saved(currentSessionId, temporaryId)) drafts.keep(currentSessionId, input)
        stopController.stopAll(); TemporaryChat.clear(context); currentSessionId = id; messages = msgs
        versions.clear(); sourceLines.clear(); citedAnswers.clear()
        branches = aside; editing = null; newProject = project; findWords = words
        input = drafts.of(id); letGo(attached); attached = emptyList(); failedSend = SendPlan.interrupted(msgs)
        error = failedSend?.let { SendPlan.interruptedNotice(it.message.content) }.orEmpty(); followUps = emptyList()
    }
    fun upsertMessages(next: List<ChatMessage>): List<ChatSession> {
        messages = next
        if (!TemporaryChat.saved(currentSessionId, temporaryId)) return sessions  // never written to the history
        val session = sessions.firstOrNull { it.id == currentSessionId }?.copy(
            messages = next, branches = branches, updatedAt = System.currentTimeMillis())
            ?: ChatSession(currentSessionId, ChatHistoryManager.titleFor(next), next, System.currentTimeMillis(),
                project = newProject, branches = branches)
        sessions = ChatHistoryManager.upsert(sessions, session)
        return sessions
    }
    // a background research that ended, or where it has got to
    fun takeReports(tasks: List<org.ecangi.agent.iaaa.BackgroundTaskStore.Task>, news: Map<String,
        org.ecangi.agent.iaaa.progress.WorkLog.Said>) {
        val all = if (busy) sessions else ResearchReports.told(ResearchReports.into(sessions, tasks,
            System.currentTimeMillis()), news)
        if (all === sessions) return
        sessions = all; all.firstOrNull { it.id == currentSessionId }?.let { messages = it.messages }
        scope.launch(Dispatchers.IO) { ChatHistoryManager.saveSessions(context, all) }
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
    org.ecangi.agent.cleanv2.components.MissedRemindersDialog()   // kept until he says he has seen them
    org.ecangi.agent.cleanv2.components.waitingActionsDialog(context, memory, approvals)
    fun takeFiles(uris: List<android.net.Uri>) {  // from the picker, or shared from another app
        if (uris.isEmpty()) return
        if (!TemporaryChat.saved(currentSessionId, temporaryId)) { error = TemporaryChat.ATTACHMENTS_UNAVAILABLE; return }
        scope.launch {
            val target = currentSessionId; val (names, problem) = intake.receive(context, uris, AttachedFiles.MAX - attached.size)
            if (target != currentSessionId) { letGo(names); return@launch }
            val all = AttachedFiles.add(attached, names); letGo(names - all.toSet())
            if (names.isNotEmpty()) { attached = all; newlyAttached = true }
            error = problem
        }
    }
    LaunchedEffect(Unit) { IncomingShare.shares.collect { share ->  // "Share → Eagle" from another app
        share ?: return@collect; IncomingShare.taken()
        share.text?.let { input = if (input.isBlank()) it else input.trimEnd() + " " + it }
        takeFiles(share.files)
    } }
    val startCamera = rememberCameraStarter(allowed = { TemporaryChat.saved(currentSessionId, temporaryId) },
        onPhoto = { attached = AttachedFiles.add(attached, listOf(it)); newlyAttached = true; if (it !in attached) { letGo(listOf(it)); error = tr("يمكن إرفاق 10 ملفات في الرسالة الواحدة") } }, onError = { error = it })
    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { uris -> takeFiles(uris) }
    fun sendMessage(retry: SendPlan.Failed? = null, spoken: String? = null) {
        if (busy) return
        if (retry == null && intake.receiving) { error = tr("انتظر حتى يكتمل استلام الملفات، أو أوقفه"); return }
        val from = ChatBranches.indexOf(messages, editing.takeIf { retry == null && spoken == null })   // the message he edited, if any
        val before = if (from == null) messages else messages.take(from)
        val plan = if (retry != null) SendPlan.retry(messages, retry)
            else SendPlan.fresh(before, spoken ?: input, attached) ?: return
        val prompt = plan.prompt; val previous = if (retry != null) plan.previous else ChatFiles.recent(AnswerVersions.context(before, versions))
        if (from != null) { branches = ChatBranches.edited(ChatBranches.Thread(messages, branches), from, plan.user).branches; versions.clear() }
        if (spoken == null) editing = null; findWords = ""
        if (retry != null) versions.clear()
        val attachment = plan.attachment; val attachedThisSend = retry == null && newlyAttached && attachment != null
        if (retry == null) { attached = emptyList(); if (spoken == null) { input = ""; DictatedWords.current.forget() } }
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
                offMain {
                    org.ecangi.agent.iaaa.screen.ScreenPolicy.attach(context); if (!temporary && !ChatHistoryManager.saveSessions(context, firstSnapshot)) error = PhoneFull.notSaved(context)
                    if (from != null && !temporary) ChatDeletion.forgetDerived(context, firstSnapshot.first { it.id == sessionId })
                }
                // «فعّل الخدمة» is answered by Eagle itself: only the owner's direct order lifts Stop.
                val assistant = (if (temporary) null else org.ecangi.agent.iaaa.screen.EnableService.reply(prompt))?.let { ChatMessage("assistant", it) } ?: run {
                val reply = org.ecangi.agent.iaaa.cite.AssessmentTurns.owned { turn ->   // C5: verdicts owned run..reply
                val response = offMain(Dispatchers.IO + journal + stream + org.ecangi.agent.iaaa.tools.PdfOcrRequest.Budget() + org.ecangi.agent.iaaa.deepmemory.ChatProject(project(), sessionId) + if (temporary) TemporaryChat else kotlin.coroutines.EmptyCoroutineContext) {
                    ChatTurn.run(context, memory, approvals, prompt, previous, turn) { if (temporary) prompt else AttachedFiles.prompt(prompt, plan.user.attachments, { FilePickerHelper.preparePictures(context, prompt, it, attachedThisSend) }) { file -> FilePickerHelper.preparePrompt(context, prompt, file, attachedThisSend) } }
                }
                offMain(Dispatchers.Default) { ChatTurn.reply(response, sourceFlow, { code -> context.getString(R.string.answer_failed, code) }, question = prompt) { coroutineContext.ensureActive() } } }
                check(currentSessionId == sessionId) { "Session changed during request" }
                reply.lines?.let { sourceLines[reply.message] = it }
                reply.cited?.let { citedAnswers[reply.message] = it }
                reply.message }
                coroutineContext.ensureActive(); check(currentSessionId == sessionId) { "Session changed during request" }
                check(assistant.content.isNotBlank() || assistant.outputs.isNotEmpty()) { "Empty response" }
                stream.close(); draftText = ""   // never the draft and the answer together (STR-08)
                val finalSnapshot = upsertMessages(messages + assistant); answered = true
                if (!temporary && !offMain { ChatHistoryManager.saveSessions(context, finalSnapshot) }) error = offMain { PhoneFull.notSaved(context) }
                if (!temporary) scope.launch { offMain { org.ecangi.agent.iaaa.screen.ScreenPolicy.stoppable { ChatSuggestions.suggest(ModelProviderFactory.create(context, freeFirstChat = true), prompt, assistant.content) } }
                    .let { if (currentSessionId == sessionId && messages.lastOrNull() == assistant && !busy) followUps = it } }
                    .also { job -> stopController.register("suggest") { job.cancel() } }
            } catch (e: CancellationException) {
                stream.close(); if (currentSessionId == sessionId) { if (!answered) { failedSend = SendPlan.Failed(plan.user, attachment, interrupted = true); keepUnfinished() }
                    error = StopNotice.forStop(org.ecangi.agent.iaaa.screen.ScreenPolicy.stopped.get(), prompt) }
            } catch (e: Exception) {
                stream.close(); if (currentSessionId == sessionId) { if (!answered) { failedSend = SendPlan.Failed(plan.user, attachment, interrupted = true); keepUnfinished() }
                    error = ChatErrorText.forError(e, prompt) }
            } finally {
                try { journal.endObservation() } finally { stopController.remove("chat"); runningJob = null; busy = false; draftText = "" }
            }
        }
        stopController.register("chat") { runningJob?.cancel() }; runningJob?.start()
    }
    val showHome = messages.isEmpty() && !busy
    /** False, after saying why, when what he touched has to wait. */
    fun free(saved: Boolean = false): Boolean = WhyNot.first(busy to WhyNot.ANSWERING, (pending != null) to WhyNot.APPROVAL,
        (saved && temporaryId == currentSessionId) to tr("غير متاح في المحادثة المؤقتة. افتح محادثة عادية أولاً."))
        ?.also { WhyNot.say(context, it) } == null
    val drawer = rememberDrawerState(DrawerValue.Closed); var tasksRequest by remember { mutableIntStateOf(0) }; var longTasksRequest by remember { mutableIntStateOf(0) }
    ModalNavigationDrawer(drawerState = drawer, drawerContent = {
        EagleDrawerContent(temporaryId == currentSessionId, onEntry = { entry -> scope.launch { drawer.close() }; when (entry) {
            DrawerEntry.CHATS -> if (free()) showHistory = true
            DrawerEntry.TEMPORARY -> if (free()) UUID.randomUUID().toString().let { temporaryId = it; openChat(it, emptyList()) }
            DrawerEntry.MEMORY -> showMemory = true
            DrawerEntry.PROMISES -> if (free(saved = true)) showPromises = true
            DrawerEntry.BACKGROUND_TASKS -> tasksRequest++
            DrawerEntry.LONG_TASKS -> longTasksRequest++
            DrawerEntry.SETTINGS -> showSettings = true
        }; Unit }) {
            OutputFilesRow(context)
            PhotoWorkspacePanel(approvalDialogOpen = pending != null, entryTag = "eagle-photo-workspace-drawer")
            androidx.compose.material3.TextButton(onClick = { scope.launch { drawer.close() }; if (free(saved = true)) showWhatsApp = true }) {
                Text(androidx.compose.ui.res.stringResource(R.string.wa_title))
            }
        }
    }) {
    Scaffold(containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = { ChatTopBar(onOpenMenu = { scope.launch { drawer.open() } }, onNewChat = { if (!busy) openChat(UUID.randomUUID().toString(), emptyList()) }, busy = busy) },
        bottomBar = {
            Column(Modifier.readable()) {
                if (busy) turnActivity(liveJournal, writing = draftText.isNotBlank())
                if (error.isNotBlank()) Text(error,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 12.dp).semantics { liveRegion = LiveRegionMode.Polite })
                ServiceStoppedBar(); phoneFullBar(busy); notificationBar(busy); intakeBar(intake)
                if (temporaryId == currentSessionId) Text(TemporaryChat.BANNER, Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.tertiary)
                else projectBar(project())
                editingBar(editing != null) { editing = null; input = ""; letGo(attached); attached = emptyList() }
                talkPanel(currentSessionId, TalkTurn(busy, { messages.lastOrNull()?.takeIf { it.role == "assistant" }?.let { VisualBlock.inWords(it.content) } }, failedSend != null, error, pending != null),
                    TalkChat({ words -> sendMessage(spoken = words); busy }, { stopController.stopAll() }, currentSessionId.let { its -> { words ->
                        if (its == currentSessionId) input = "$input $words".trim()
                        else if (TemporaryChat.saved(its, temporaryId)) drafts.keep(its, (drafts.of(its) + " " + words).trim()) } }))
                BackgroundTaskInputs(tasksRequest = tasksRequest, longTasksRequest = longTasksRequest,
                    input = input, onInputChange = { input = it }, busy = busy,
                    onSend = { keyboard?.hide(); sendMessage() }, onNormalStop = { stopController.stopAll() },
                    onAttach = { if (TemporaryChat.saved(currentSessionId, temporaryId)) fileLauncher.launch("*/*") else error = TemporaryChat.ATTACHMENTS_UNAVAILABLE }, attachments = attached, onRemoveAttachment = { gone -> attached = attached - gone; letGo(listOf(gone)) }, onCamera = startCamera,
                    onError = { error = it }, approvalDialogOpen = pending != null, showLongTaskEntry = false, onTasks = ::takeReports)
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            liveJournal?.let { journal ->
                val events by journal.events.collectAsState(Dispatchers.Main.immediate)
                LiveWorkspacePanel(events, approvalDialogOpen = pending != null)
            }
            ChatThreadNavigation(currentSessionId, shownMessages, busy, modifier = Modifier.weight(1f).readable(), approvalDialogOpen = pending != null, find = findWords,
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
        onNewInProject = { name -> if (free()) { openChat(UUID.randomUUID().toString(), emptyList(), project = name); showHistory = false } },
        onSelect = { chosen, words ->
            if (free()) { openChat(chosen.id, chosen.messages, chosen.branches, words = words); showHistory = false }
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
    if (showSettings) settingsScreen { showSettings = false }
}
