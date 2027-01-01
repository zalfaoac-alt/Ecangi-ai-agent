package org.ecangi.agent.e2e

import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.ecangi.agent.cleanv2.components.DeepMemoryScreen
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.ecangi.agent.iaaa.deepmemory.erased
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** MEM-13, 14, 15 as he does them himself: see all of it, find one line, correct it, and delete it for good. */
@RunWith(AndroidJUnit4::class)
class MemoryInspectionDeviceTest {
    @get:Rule(order = 0) val folder = OwnFolder()
    @get:Rule(order = 1) val compose = createComposeRule()
    private val store get() = DeepMemory.facts(folder.context)
    private fun live() = store.all().filterNot { it.erased }

    @Before fun fill() {
        // The oldest of many: it stood below everything the screen used to show.
        store.add("موعد الطبيب يوم الاثنين", FactStore.Kind.FACT, now = 1)
        repeat(60) { store.add("line number $it", FactStore.Kind.FACT, now = 10L + it) }
    }

    private fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

    @Test fun heReachesEveryLineCorrectsOneAndDeletesItForGood() {
        compose.setContent { CompositionLocalProvider(
            LocalActivityResultRegistryOwner provides LocalActivityResultRegistryOwner.current!!, LocalContext provides folder.context) { DeepMemoryScreen(onDismiss = {}) } }
        compose.onAllNodesWithText("موعد الطبيب يوم الاثنين", substring = true).assertCountEquals(0)
        tap(tr("عرض المزيد (بقي %s)", 11))
        compose.onNodeWithText("موعد الطبيب يوم الاثنين", substring = true).performScrollTo().assertIsDisplayed()

        compose.onNode(hasSetTextAction() and hasText(tr("ابحث فيما يتذكره"))).performScrollTo().performTextInput("الطبيب")
        compose.waitForIdle()
        compose.onAllNodesWithText("line number", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText(tr("تعديل")).onLast().performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasText("موعد الطبيب يوم الاثنين")).performTextReplacement("موعد الطبيب يوم الثلاثاء")
        tap(tr("حفظ"))
        compose.waitForIdle()
        val corrected = live().single { "الطبيب" in it.text }
        assertEquals("موعد الطبيب يوم الثلاثاء", corrected.text)
        assertEquals("his own correction is confirmed", FactStore.Status.CONFIRMED, corrected.status)
        assertEquals(listOf("موعد الطبيب يوم الاثنين"), corrected.history.map { it.text })

        compose.onAllNodesWithText(tr("سلة")).onLast().performScrollTo().performClick()
        compose.waitForIdle()
        assertFalse(live().any { it.id == corrected.id })
        tap(tr("سلة المحذوفات (%s)", 1))
        compose.onAllNodesWithText(tr("حذف نهائي")).onFirst().performScrollTo().performClick()
        compose.onAllNodesWithText(tr("احذف نهائيًا")).onLast().performClick()
        compose.waitForIdle()
        assertTrue("no word of it is left", store.all(includeTrashed = true).none { "الطبيب" in it.toString() })
        assertEquals("nothing else was touched", 60, live().size)
    }
}
