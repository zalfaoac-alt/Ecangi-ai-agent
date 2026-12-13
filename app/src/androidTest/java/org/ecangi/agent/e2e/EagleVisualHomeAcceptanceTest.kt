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
        val provider = "com.android.externalstorage.documents"
        val documentId = "primary:Download/$folder"
        val uri = DocumentsContract.buildDocumentUri(provider, documentId)
        val tree = DocumentsContract.buildTreeDocumentUri(provider, documentId)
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
        fun pickerButton(confirm: Boolean, accept: Boolean = true): AccessibilityNodeInfo? {
            val window = automation.rootInActiveWindow ?: return null
            if (window.packageName?.toString() !in setOf("com.android.documentsui", "com.google.android.documentsui")) return null
            val hasMessage = window.findAccessibilityNodeInfosByViewId("android:id/message").any { it.isVisibleToUser }
            if (confirm != hasMessage) return null
            val buttonId = if (accept) "android:id/button1" else "android:id/button2"
            return window.findAccessibilityNodeInfosByViewId(buttonId).singleOrNull { it.isEnabled && it.isVisibleToUser }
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
            fun clickPickerButton(confirm: Boolean, accept: Boolean = true) {
                try {
                    awaitPickerTransition { pickerButton(confirm, accept) != null }
                } catch (failure: AssertionError) {
                    val root = automation.rootInActiveWindow
                    android.util.Log.w("EagleTaskUi", "Folder picker window: package=${root?.packageName}; confirm=$confirm; accept=$accept")
                    fun logTree(node: AccessibilityNodeInfo?, depth: Int) {
                        if (node == null || depth > 12) return
                        android.util.Log.w("EagleTaskUi", "Picker node depth=$depth id=${node.viewIdResourceName} " +
                            "type=${node.className} visible=${node.isVisibleToUser} enabled=${node.isEnabled} " +
                            "fixtureTitle=${node.text?.toString() == folder} childCount=${node.childCount}")
                        repeat(node.childCount) { logTree(node.getChild(it), depth + 1) }
                    }
                    logTree(root, 0)
                    throw failure
                }
                assertTrue("Expected the real Android picker action (confirmation=$confirm, accept=$accept)",
                    pickerButton(confirm, accept)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)
            }
            fun treeReadable() = context.checkUriPermission(tree, android.os.Process.myPid(), android.os.Process.myUid(),
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED
            val originalFlags = automation.serviceInfo.flags
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = originalFlags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            }
            try {
                compose.onNodeWithText(choose).performClick()
                clickPickerButton(confirm = false)
                clickPickerButton(confirm = true, accept = false)
                awaitPickerTransition { pickerButton(confirm = false) != null }
                assertTrue("Declining the actual system consent must not grant this folder", !treeReadable())
                clickPickerButton(confirm = false)
                clickPickerButton(confirm = true)
            } finally {
                automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
            }
            val changed = context.getString(R.string.phone_folder_change)
            awaitPickerTransition {
                folderScreenResumed() && compose.onAllNodesWithText(changed).fetchSemanticsNodes().size == 1
            }
            assertTrue("Accepting the actual system consent must grant the selected tree", treeReadable())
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
