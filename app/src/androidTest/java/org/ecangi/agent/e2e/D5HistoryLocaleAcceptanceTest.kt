package org.ecangi.agent.e2e

import android.app.LocaleManager
import android.os.LocaleList
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.getOrNull
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.cleanv2.components.ChatTopBar
import org.ecangi.agent.cleanv2.components.HistoryDialog
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalTestApi::class)
class D5HistoryLocaleAcceptanceTest {
    @get:Rule val failedFrames = ScreenshotOnFailure()

    private data class LocaleCase(
        val code: String, val top: String, val history: String, val search: String,
        val messages: String, val rename: String, val name: String, val cancel: String,
        val move: String, val trash: String, val trashTitle: String, val restore: String,
        val close: String
    )
    private val locales = listOf(
        LocaleCase("en", "History",
            "Chat history", "Search chats", "2 messages", "Rename", "Conversation name", "Cancel",
            "Move to trash", "Trash", "Chat trash", "Restore", "Close"),
        LocaleCase("ar", "سجل المحادثات",
            "المحادثات السابقة", "ابحث في المحادثات", "رسالتان", "إعادة تسمية", "اسم المحادثة", "إلغاء",
            "نقل إلى السلة", "السلة", "سلة المحادثات", "استرجاع", "إغلاق"),
        LocaleCase("fr", "Historique",
            "Historique des conversations", "Rechercher dans les conversations", "2 messages", "Renommer",
            "Nom de la conversation", "Annuler", "Déplacer vers la corbeille", "Corbeille",
            "Corbeille des conversations", "Restaurer", "Fermer")
    )


    @Test fun englishHistoryUsesWindowLocale() = historyIn(locales[0])
    @Test fun arabicHistoryUsesWindowLocale() = historyIn(locales[1])
    @Test fun frenchHistoryUsesWindowLocale() = historyIn(locales[2])

    @Test fun arabicMessageCountsCoverZeroOneTwoFewAndMany() = messageCounts(
        "ar", listOf("لا رسائل", "رسالة واحدة", "رسالتان", "3 رسائل", "11 رسالة")
    )

    @Test fun englishMessageCountsIncludeZeroAndSingular() = messageCounts(
        "en", listOf("0 messages", "1 message", "2 messages", "3 messages", "11 messages")
    )

    @Test fun frenchMessageCountsIncludeZeroAndSingular() = messageCounts(
        "fr", listOf("0 message", "1 message", "2 messages", "3 messages", "11 messages")
    )

    private fun messageCounts(code: String, expected: List<String>) = withLocale(code) {
        val counts = listOf(0, 1, 2, 3, 11)
        val selected = mutableStateOf(0)
        val sessions = counts.map { count ->
            ChatSession("count-$count", "Count fixture", List(count) { ChatMessage("user", "Fixture") }, 1)
        }
        runAndroidComposeUiTest<ComponentActivity> {
            assertEquals(code, activity?.resources?.configuration?.locales?.get(0)?.language)
            setContent {
                MaterialTheme {
                    HistoryDialog(listOf(sessions[selected.value]), onSelect = {}, onDismiss = {})
                }
            }
            expected.forEachIndexed { index, label ->
                runOnIdle { selected.value = index }
                onNode(SemanticsMatcher("localized count: $label") { node ->
                    val strings = node.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text).orEmpty()
                    strings.any { annotated ->
                        annotated.text.map { char ->
                            Character.digit(char, 10).takeIf { it >= 0 }?.digitToChar() ?: char
                        }.joinToString("") == label
                    }
                }, useUnmergedTree = true).assertIsDisplayed()
            }
        }
    }

    private fun withLocale(code: String, block: () -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val localeManager = checkNotNull(context.getSystemService(LocaleManager::class.java))
        val previous = localeManager.applicationLocales
        try {
            localeManager.applicationLocales = LocaleList.forLanguageTags(code)
            block()
        } finally {
            localeManager.applicationLocales = previous
        }
    }

    private fun historyIn(locale: LocaleCase) = withLocale(locale.code) {
        runAndroidComposeUiTest<ComponentActivity> {
            assertEquals(locale.code, activity?.resources?.configuration?.locales?.get(0)?.language)
            val open = mutableStateOf(false)
            val sessions = listOf(
                ChatSession("active", "Fixture active", listOf(ChatMessage("user", "One"), ChatMessage("assistant", "Two")), 2),
                ChatSession("trash", "Fixture trashed", emptyList(), 1, trashed = true)
            )
            setContent {
                MaterialTheme {
                    ChatTopBar({ open.value = true }, {}, onShowMemory = {}, onShowSettings = {})
                    if (open.value) HistoryDialog(sessions, onSelect = {}, onDismiss = { open.value = false }, activeRequest = "active")
                }
            }
            onNodeWithContentDescription(locale.top).assertIsDisplayed().performClick()
            onNode(hasText(locale.history) and hasAnyAncestor(isDialog())).assertIsDisplayed()
            onNodeWithText(locale.messages, useUnmergedTree = true).assertIsDisplayed()
            val search = onNode(hasSetTextAction())
            onNodeWithText(locale.search, useUnmergedTree = true).assertIsDisplayed()
            search.performTextReplacement("no fixture matches")
            onNodeWithText("Fixture active", useUnmergedTree = true).assertDoesNotExist()
            search.performTextReplacement("")
            onNodeWithText(locale.move).assertIsNotEnabled()
            onNodeWithText(locale.rename).performClick()
            onNodeWithText(locale.name).assertExists()
            onNodeWithText(locale.cancel).performClick()
            onNode(hasText(locale.trash) and hasClickAction()).performClick()
            onNode(hasText(locale.trashTitle) and hasAnyAncestor(isDialog())).assertIsDisplayed()
            onNodeWithText(locale.restore).assertIsEnabled()
            onNodeWithText(locale.close).performClick()
        }
    }
}
