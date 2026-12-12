package org.ecangi.agent.e2e

import android.content.ContentValues
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.components.PhoneFolderSearchDialog
import java.util.UUID
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EagleVisualHomeAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()

    @Test fun opensOnNavyWorkspaceWithRealVoiceAndPhotoEntryPoints() {
        compose.onNodeWithTag("eagle-navy-gradient").assertIsDisplayed()
        compose.onNodeWithTag("eagle-command-home").assertIsDisplayed()
        assertMinimumTarget(compose.onNodeWithTag("eagle-primary-voice"))
        compose.onNodeWithTag("eagle-quick-actions").assertIsDisplayed()
        listOf("Search", "Jobs", "Make a quiz").forEach { name ->
            assertMinimumTarget(compose.onNode(hasText(name) and hasClickAction()))
        }
        assertMinimumTarget(compose.onNodeWithTag("eagle-photo-workspace"))
        compose.onNodeWithText("Search", ignoreCase = false).assertIsDisplayed().performClick()
        compose.onNode(hasSetTextAction()).assertTextContains("Search for", substring = true)
        EmulatorEvidence.capturePixels("eagle_navy_home_and_actions", compose.onRoot().captureToImage().asAndroidBitmap())
        compose.onNodeWithTag("eagle-photo-workspace").performClick()
        compose.onNodeWithTag("eagle-photo-preview-pick").assertIsDisplayed()
    }
    @Test fun actualFolderPickerGrantsOnlyTheSelectedTreeAndSearchesItsContent() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val automation = instrumentation.uiAutomation
        val context = instrumentation.targetContext
        val suffix = UUID.randomUUID().toString().substring(0, 8)
        val folder = "EagleFixture-$suffix"
        val uri = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Download/$folder")
        val payload = "fixture-search-$suffix"
        val resolver = context.contentResolver
        val created = mutableListOf<android.net.Uri>()
        fun fixture(name: String, relativePath: String) {
            val row = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val file = requireNotNull(resolver.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), row))
            created.add(file)
            requireNotNull(resolver.openOutputStream(file)).use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            check(resolver.update(file, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) == 1)
        }
        fun pickerButton(confirm: Boolean): AccessibilityNodeInfo? {
            val window = automation.rootInActiveWindow ?: return null
            if (window.packageName?.toString() !in setOf("com.android.documentsui", "com.google.android.documentsui")) return null
            val hasMessage = window.findAccessibilityNodeInfosByViewId("android:id/message").any { it.isVisibleToUser }
            if (confirm != hasMessage) return null
            return window.findAccessibilityNodeInfosByViewId("android:id/button1").singleOrNull { it.isEnabled && it.isVisibleToUser }
        }
        val expected = context.getString(R.string.phone_folder_totals, 1, 1)
        val action = context.getString(R.string.phone_folder_search)
        val choose = context.getString(R.string.phone_folder_choose)
        try {
            fixture("report.txt", "Download/$folder/")
            fixture("EagleOutside-$suffix.txt", "Download/")
            compose.runOnUiThread {
                compose.activity.setContent { MaterialTheme { PhoneFolderSearchDialog(initialFolder = uri) {} } }
            }
            compose.onNodeWithText(context.getString(R.string.phone_folder_query)).performTextInput(payload)
            compose.onNodeWithText(action).assertIsNotEnabled()
            val deadline = android.os.SystemClock.elapsedRealtime() + 45_000L
            fun awaitPickerTransition(condition: () -> Boolean) {
                val remaining = deadline - android.os.SystemClock.elapsedRealtime()
                check(remaining > 0L) { "Folder-picker acceptance deadline elapsed" }
                compose.waitUntil(remaining, condition)
            }
            fun folderScreenResumed(): Boolean =
                compose.activityRule.scenario.state == androidx.lifecycle.Lifecycle.State.RESUMED &&
                    automation.rootInActiveWindow?.packageName?.toString() == context.packageName
            fun clickPickerButton(confirm: Boolean) {
                awaitPickerTransition { pickerButton(confirm) != null }
                assertTrue("Expected the real Android picker action (confirmation=$confirm)",
                    pickerButton(confirm)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)
            }
            val originalFlags = automation.serviceInfo.flags
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = originalFlags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
            try {
                compose.onNodeWithText(choose).performClick()
                awaitPickerTransition { pickerButton(confirm = false) != null }
                assertTrue("The real picker must handle Back",
                    automation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK))
                awaitPickerTransition(::folderScreenResumed)
                compose.onNodeWithText(action).assertIsDisplayed().assertIsNotEnabled()
                compose.onNodeWithText(choose).performClick()
                clickPickerButton(confirm = false)
                clickPickerButton(confirm = true)
            } finally {
                automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
            }
            val changed = context.getString(R.string.phone_folder_change)
            awaitPickerTransition {
                folderScreenResumed() && compose.onAllNodesWithText(changed).fetchSemanticsNodes().size == 1
            }
            compose.onNodeWithText(action).assertIsEnabled().performClick()
            awaitPickerTransition {
                folderScreenResumed() && compose.onAllNodesWithText(expected).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText(expected).assertIsDisplayed()
            compose.onNodeWithText("report.txt").assertIsDisplayed()
            compose.onNodeWithText("EagleOutside-$suffix.txt").assertDoesNotExist()
        } finally {
            created.forEach { resolver.delete(it, null, null) }
        }
    }

    @Test fun backgroundOriginCannotWriteNavigationSnapshotOnItsOwnThread() = kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
        val main = android.os.Looper.getMainLooper()
        assertTrue(android.os.Looper.myLooper() != main)
        val position = androidx.compose.runtime.mutableStateOf(0)
        org.ecangi.agent.cleanv2.navigationOnMain {
            assertTrue("navigation mutations must run on the Android UI thread", android.os.Looper.myLooper() == main)
            position.value = 1
        }
        assertTrue(position.value == 1)
    }

    private fun assertMinimumTarget(target: SemanticsNodeInteraction) {
        val size = target.assertIsDisplayed().assertHasClickAction().fetchSemanticsNode().size
        val minPx = (48 * compose.activity.resources.displayMetrics.density).toInt()
        assertTrue("Expected at least 48dp for both touch dimensions, found ${size.width}x${size.height}px",
            size.width >= minPx && size.height >= minPx)
    }
}
