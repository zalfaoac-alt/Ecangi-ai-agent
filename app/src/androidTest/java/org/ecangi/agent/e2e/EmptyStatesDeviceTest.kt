package org.ecangi.agent.e2e

import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.ecangi.agent.cleanv2.components.*
import org.ecangi.agent.cleanv2.tr
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** UI-19: on a new phone every list says that it is empty, and where it can, what fills it. */
@RunWith(AndroidJUnit4::class)
class EmptyStatesDeviceTest {
    @get:Rule(order = 0) val folder = OwnFolder()
    @get:Rule(order = 1) val compose = createComposeRule()

    private val lists: List<Triple<String, String, @Composable () -> Unit>> get() = listOf(
        Triple("chats", tr("لا توجد محادثات."), { HistoryDialog(emptyList(), { _, _ -> }, {}) }),
        Triple("memory", tr("لا شيء بعد. قل لإيجل ما تريد أن يتذكره."), { DeepMemoryScreen { } }),
        Triple("tasks", tr("لا توجد مهام. اطلب من إيجل مهمة على مراحل وستظهر هنا."), { LongTasksDialog { } }),
        Triple("servers", tr("لا خوادم بعد. أضف أول خادم من هنا."), { McpToolsScreen { } }),
        Triple("notices", tr("لا إشعارات بعد."), { noticeSettingsDialog { } }),
        Triple("proposals", emptyProposalsText(), { ProposalsScreen { } }),
        Triple("accounts", AccountsText.empty("en"), { accountsDialog("en") { } }))

    private fun open(content: @Composable () -> Unit) = compose.setContent { CompositionLocalProvider(
        LocalActivityResultRegistryOwner provides LocalActivityResultRegistryOwner.current!!,
        LocalContext provides folder.context) { content() } }

    @Test fun everyEmptyListSaysSo() {
        val shown = mutableStateOf(0)
        val silent = ArrayList<String>()
        open { key(shown.value) { lists[shown.value].third() } }
        lists.forEachIndexed { index, (title, words, _) ->
            shown.value = index
            runCatching { compose.waitUntil(5_000) {
                compose.waitForIdle(); compose.onAllNodesWithText(words, substring = true).fetchSemanticsNodes().isNotEmpty() } }
                .onFailure { silent += "$title: $words" }
        }
        assertEquals(emptyList<String>(), silent)
    }

    @Test fun anEmptyTrashSaysSoWhenItIsOpened() {
        open { DeepMemoryScreen { } }
        compose.onAllNodesWithText(tr("السلة فارغة.")).assertCountEquals(0)
        compose.onNodeWithText(tr("سلة المحذوفات (%s)", 0)).performScrollTo().performClick()
        compose.onNodeWithText(tr("السلة فارغة.")).performScrollTo().assertExists()
    }
}
