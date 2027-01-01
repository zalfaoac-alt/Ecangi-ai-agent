package org.ecangi.agent.cleanv2

import org.ecangi.agent.cleanv2.components.WhyNot
import org.ecangi.agent.cleanv2.components.why
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.QuestionAnswer
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.cleanv2.components.EaglePalette
import org.ecangi.agent.cleanv2.components.chatFindBar
import org.ecangi.agent.cleanv2.voice.voiceStaysWithChat
import org.ecangi.agent.cleanv2.components.liveDraft

internal data class ChatQuestionAnchor(val index: Int, val number: Int, val preview: String)
private val whiteSpace = Regex("\\s+")

internal fun chatQuestionAnchors(messages: List<ChatMessage>): List<ChatQuestionAnchor> = buildList {
    for ((index, message) in messages.withIndex()) {
        if (message.role != "user") continue
        val text = message.content.trim().replace(whiteSpace, " ")
        val preview = if (text.length <= 88) text
            else text.take(88).trimEnd { it.isWhitespace() || it.isHighSurrogate() } + "…"
        add(ChatQuestionAnchor(index, size + 1, preview))
    }
}

/** Preserve the visible bubble if a resumed answer is inserted above it. Keys never contain conversation text. */
internal fun chatTimelineKeys(messages: List<ChatMessage>): List<String> {
    val counts = mutableMapOf<Pair<String, Long>, Int>()
    return messages.map { message ->
        val identity = message.role to message.timestamp
        val occurrence = counts.getOrDefault(identity, 0)
        counts[identity] = occurrence + 1
        "message:${identity.first}:${identity.second}:$occurrence"
    }
}

private fun draftKey(question: String?) = "draft:$question"

/** The answer takes the place its draft had, so the line he is reading does not move when it is complete (STR-10). */
internal fun answerInDraftPlace(messages: List<ChatMessage>, keys: List<String>, drafted: Set<String>): List<String> =
    keys.mapIndexed { index, key ->
        val question = keys.getOrNull(index - 1)
        if (question in drafted && messages[index].role == "assistant" && messages[index - 1].role == "user")
            draftKey(question) else key
    }

/** Do not bury a short last answer above optional follow-up buttons on a small viewport. */
private suspend fun LazyListState.scrollToConversationEnd(tailIndex: Int, lastMessage: Int) {
    scrollToItem(tailIndex)
    if (lastMessage < 0) return
    val layout = layoutInfo
    val last = layout.visibleItemsInfo.firstOrNull { it.index == lastMessage }
    val viewport = layout.viewportEndOffset - layout.viewportStartOffset
    if (last == null || (last.size <= viewport && last.offset < layout.viewportStartOffset)) {
        scrollToItem(lastMessage)
    }
}

@Composable
internal fun ChatThreadNavigation(
    sessionId: String,
    messages: List<ChatMessage>,
    busy: Boolean,
    modifier: Modifier = Modifier,
    emptyContent: @Composable () -> Unit,
    footer: @Composable () -> Unit,
    accessory: @Composable () -> Unit = {},
    approvalDialogOpen: Boolean = false,
    /** Words the chat was found by in the list: it opens at them, with the search bar ready. */
    find: String = "",
    /** The answer while it is being written, or null. It grows in its own place, where the answer then stays. */
    draft: String? = null,
    message: @Composable (ChatMessage) -> Unit
) = key(sessionId, find) {
    voiceStaysWithChat(sessionId)
    val direction = LocalLayoutDirection.current
    val scroll = rememberLazyListState()
    val scope = rememberMainScope()
    val anchors = remember(messages) { chatQuestionAnchors(messages) }
    val writing = !draft.isNullOrBlank()
    val drafted = remember { mutableSetOf<String>() }
    val messageKeys = remember(messages, writing) {
        val keys = chatTimelineKeys(messages)
        if (writing) keys.lastOrNull()?.let(drafted::add)
        answerInDraftPlace(messages, keys, drafted)
    }
    val newestQuestion = anchors.lastOrNull()
    val newestKey = newestQuestion?.let { messageKeys[it.index] }
    var displayedNewestKey by remember { mutableStateOf(newestKey) }
    val hasThread = messages.isNotEmpty() || busy
    val tailIndex = messages.size + (if (writing) 2 else 1) // Any draft, the footer then an explicit last item, even after a screen-tall answer.
    val currentCount by rememberUpdatedState(messages.size)
    var following by remember { mutableStateOf(find.isBlank()) }
    var bottomRequest by remember { mutableIntStateOf(0) }
    var manualScroll by remember { mutableStateOf(false) }
    var ladderOpen by remember { mutableStateOf(false) }
    var finding by remember { mutableStateOf(find.isNotBlank()) }
    var found by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(approvalDialogOpen) { if (approvalDialogOpen) ladderOpen = false }

    val gestures = remember(scroll) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) {
                    manualScroll = true
                    if (available.y > 0f && scroll.canScrollBackward) following = false
                }
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(scroll) {
        snapshotFlow { Triple(manualScroll, scroll.isScrollInProgress, scroll.canScrollForward) }
            .collect { (manual, inProgress, canAdvance) ->
                if (manual && !inProgress) {
                    following = !canAdvance
                    manualScroll = false
                }
            }
    }
    LaunchedEffect(messages, busy, bottomRequest) {
        // Keep Flow collection in the composition coroutine. Only the operation that
        // forces a view remeasurement needs to cross onto Android's main dispatcher.
        val sentQuestion = newestQuestion?.takeIf {
            busy && it.index == messages.lastIndex && newestKey != displayedNewestKey
        }
        displayedNewestKey = newestKey
        if (sentQuestion != null) { manualScroll = false; following = true }
        if (following && hasThread) {
            snapshotFlow { scroll.layoutInfo.totalItemsCount }.first { it == tailIndex + 1 }
            withContext(Dispatchers.Main) {
                // A manual jump may have happened while the new layout was being measured.
                if (following) {
                    if (sentQuestion != null) scroll.scrollToItem(sentQuestion.index)
                    else scroll.scrollToConversationEnd(tailIndex, messages.lastIndex)
                }
            }
        }
    }

    // STR-10..12: the growing answer is followed only while he is at its end; one touch upwards and it stays still.
    LaunchedEffect(draft?.length) {
        if (writing && following && !manualScroll) withContext(Dispatchers.Main) {
            if (following && !manualScroll) scroll.scrollToItem(tailIndex)
        }
    }

    // UI-16: when the keyboard opens (or his own words need more lines), the last message stays in sight. Also while an
    // answer is awaited: a slow phone opens the keyboard after he has sent, and it covered the question he just asked.
    val stayAtEnd by rememberUpdatedState<suspend () -> Unit> {
        when {
            !hasThread -> Unit
            writing -> scroll.scrollToItem(tailIndex)
            busy && messages.lastOrNull()?.role == "user" -> scroll.scrollToItem(messages.lastIndex)
            else -> scroll.scrollToConversationEnd(tailIndex, messages.lastIndex)
        }
    }
    LaunchedEffect(scroll) {
        var before = 0
        snapshotFlow { scroll.layoutInfo.viewportSize.height }.collect { now ->
            if (now in 1 until before && following) withContext(Dispatchers.Main) { stayAtEnd() }
            before = now
        }
    }

    fun jumpTo(index: Int) {
        manualScroll = false
        following = false
        scope.launch(Dispatchers.Main) {
            if (index in 0 until currentCount) scroll.scrollToItem(index)
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    if (!hasThread) emptyContent()
                    else Column {
                    if (finding) chatFindBar(messages, { found = it; it?.let(::jumpTo) }, find) { finding = false }
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().nestedScroll(gestures).testTag("eagle-chat-thread"),
                        state = scroll,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        itemsIndexed(messages, key = { index, _ -> messageKeys[index] }) { index, bubble ->
                            Box(Modifier.testTag("eagle-chat-message-$index").then(if (index != found) Modifier else
                                Modifier.border(2.dp, EaglePalette.Amber, RoundedCornerShape(12.dp)))) { message(bubble) }
                        }
                        if (writing) item(key = draftKey(messageKeys.lastOrNull())) { liveDraft(draft.orEmpty()) }
                        item(key = "footer") { footer() }
                        item(key = "tail") { Spacer(Modifier.height(1.dp)) }
                    } }
                }
                Column(
                    Modifier.width(48.dp).fillMaxHeight().verticalScroll(rememberScrollState())
                        .testTag("eagle-chat-navigation"),
                    horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally
                ) {
                    accessory()
                    val navColors = IconButtonDefaults.iconButtonColors(
                        contentColor = EaglePalette.Subtle, disabledContentColor = EaglePalette.Subtle.copy(alpha = .38f)
                    )
                    IconButton(onClick = { jumpTo(0) }, enabled = messages.isNotEmpty(),
                        modifier = Modifier.testTag("eagle-chat-top").why(WhyNot.first(messages.isEmpty() to tr("المحادثة فارغة بعد."))), colors = navColors) {
                        Icon(Icons.Default.ArrowUpward, stringResource(R.string.chat_nav_top))
                    }
                    IconButton(onClick = { ladderOpen = true }, enabled = !approvalDialogOpen, modifier = Modifier.testTag("eagle-chat-questions").why(WhyNot.approval(approvalDialogOpen)), colors = navColors) {
                        Icon(Icons.Default.FormatListNumbered, stringResource(R.string.chat_nav_questions))
                    }
                    IconButton(onClick = { anchors.lastOrNull()?.let { jumpTo(it.index) } },
                        enabled = anchors.isNotEmpty(), modifier = Modifier.testTag("eagle-chat-latest-question").why(WhyNot.first(anchors.isEmpty() to tr("لا أسئلة في هذه المحادثة بعد."))), colors = navColors) {
                        Icon(Icons.Default.QuestionAnswer, stringResource(R.string.chat_nav_latest_question))
                    }
                    IconButton(onClick = { finding = true }, enabled = messages.isNotEmpty(),
                        modifier = Modifier.testTag("eagle-chat-search").why(WhyNot.first(messages.isEmpty() to tr("المحادثة فارغة بعد."))), colors = navColors) {
                        Icon(Icons.Default.Search, tr("ابحث في هذه المحادثة"))
                    }
                    IconButton(onClick = {
                        manualScroll = false
                        following = true
                        bottomRequest++
                    }, enabled = hasThread, modifier = Modifier.testTag("eagle-chat-bottom").why(WhyNot.first(!hasThread to tr("المحادثة فارغة بعد."))), colors = navColors) {
                        Icon(Icons.Default.ArrowDownward, stringResource(R.string.chat_nav_bottom))
                    }
                }
            }
        }
    }

    if (ladderOpen && !approvalDialogOpen) {
        AlertDialog(onDismissRequest = { ladderOpen = false },
            title = { Text(stringResource(R.string.chat_nav_questions)) },
            text = {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 340.dp).testTag("eagle-chat-question-list")) {
                    if (anchors.isEmpty()) item(key = "empty") { Text(stringResource(R.string.chat_nav_empty)) }
                    items(anchors.asReversed(), key = { it.number }) { anchor ->
                        TextButton(
                            onClick = { ladderOpen = false; jumpTo(anchor.index) },
                            modifier = Modifier.fillMaxWidth().testTag("eagle-chat-question-${anchor.number}")
                        ) {
                            Text(
                                stringResource(R.string.chat_nav_numbered_question, anchor.number,
                                    anchor.preview.ifBlank { stringResource(R.string.chat_nav_attachment) }),
                                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { ladderOpen = false }) {
                Text(stringResource(R.string.action_close))
            } }
        )
    }
}
