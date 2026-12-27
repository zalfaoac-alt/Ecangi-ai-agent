package org.ecangi.agent.e2e

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.*
import org.ecangi.agent.cleanv2.voice.voiceDialog

/** Every screen of Eagle with its name, for the tests that walk through all of them. */
internal object EveryScreen {
    private val pie = ChartSpec.parse("""{"title":"Budget","type":"pie","labels":["Rent","Food"],"values":[60,40]}""")

    /** Screens that allow no picture of themselves. */
    val SECRET = setOf("recovery")

    /** [chat] holds one question and its answer; [typed] stands in the message box. */
    fun of(language: String, chat: ChatSession, typed: String): List<Pair<String, @Composable () -> Unit>> = listOf(
        "home" to { ChatEmptyState({}, false, showSavedTasks = false) { } },
        "messages" to { Column { ChatMessageItem(chat.messages.first(), onEdit = {}); ChatMessageItem(chat.messages.last(), onRegenerate = {}) } },
        "input" to { ChatInputBar(typed, {}, false, {}, {}, {}, {}) },
        "input while answering" to { ChatInputBar("", {}, true, {}, {}, {}, {}) },
        "top bar" to { ChatTopBar({}, {}) },
        "drawer" to { EagleDrawerContent(false, {}) { } },
        "settings" to { settingsScreen { } },
        "keys" to { serviceKeysDialog { } },
        "history" to { HistoryDialog(listOf(chat), { _, _ -> }, {}) },
        "share" to { shareChatDialog(chat) { } },
        "find" to { chatFindBar(chat.messages, {}) { } },
        "notices" to { noticeSettingsDialog { } },
        "voice" to { voiceDialog { } },
        "accounts" to { accountsDialog(language) { } },
        "recovery" to { recoveryScreen { } },
        "deep memory" to { DeepMemoryScreen { } },
        "learning" to { learningScreen { } },
        "proposals" to { ProposalsScreen { } },
        "tools" to { McpToolsScreen { } },
        "modules" to { ModulesScreen { } },
        "tasks" to { LongTasksDialog { } },
        "health" to { HealthDialog { } },
        "files" to { Column(Modifier.verticalScroll(rememberScrollState())) {
            AttachmentThumb("report.pdf", 64, {}); OutputFileCard("missing.docx") } },
        "chart" to { pie?.let { chartView(it) } }
    )
}
