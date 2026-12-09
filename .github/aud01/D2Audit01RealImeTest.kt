package org.ecangi.agent.e2e

import android.view.WindowInsets
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.platform.app.InstrumentationRegistry

@RunWith(AndroidJUnit4::class)
class D2Audit01RealImeTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()

    @Test fun realKeyboardIsVisibleForTheFocusedComposer() {
        val inst = InstrumentationRegistry.getInstrumentation()
        compose.onNode(hasSetTextAction()).performClick()
        compose.waitUntil(12_000) {
            var visible = false
            compose.activityRule.scenario.onActivity { activity ->
                visible = activity.window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true
            }
            visible
        }
        val emulatorIme = inst.uiAutomation.executeShellCommand("settings get secure default_input_method")
        val ime = android.os.ParcelFileDescriptor.AutoCloseInputStream(emulatorIme).bufferedReader().use { it.readText().trim() }
        check(ime.contains('/')) { "No system input method selected" }
        android.util.Log.i("D2Audit01Ime", "software_ime_visible=true selected=$ime")
    }
}
