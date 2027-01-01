package org.ecangi.agent.e2e

import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.foundation.clickable
import androidx.compose.ui.Modifier
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.offMain
import org.ecangi.agent.cleanv2.rememberMainScope
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/** What a screen does after its background work is on the main thread, whoever drives the screen. */
@RunWith(AndroidJUnit4::class)
class MainScopeDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val onMain = CopyOnWriteArrayList<Pair<String, Boolean>>()
    private fun note(where: String) { onMain += where to (Looper.myLooper() == Looper.getMainLooper()) }

    @Test fun theScreenIsWrittenFromTheMainThreadOnly() {
        compose.setContent {
            val scope = rememberMainScope()
            var seen by remember { mutableStateOf("waiting") }
            LaunchedEffect(Unit) {
                offMain { note("work"); Thread.sleep(PAUSE) }
                note("after an effect")
            }
            Column {
                Text("Tap", Modifier.clickable { scope.launch {
                    withContext(Dispatchers.IO) { Thread.sleep(PAUSE) }
                    note("after a tap")
                    seen = "done"
                } })
                Text(seen)
            }
        }
        compose.onNodeWithText("Tap").performClick()
        compose.waitUntil(5_000) { compose.waitForIdle(); onMain.size == 3 }
        compose.onNodeWithText("done").assertExists()
        assertEquals(mapOf("work" to false, "after an effect" to true, "after a tap" to true), onMain.toMap())
    }

    private companion object { const val PAUSE = 100L }
}
