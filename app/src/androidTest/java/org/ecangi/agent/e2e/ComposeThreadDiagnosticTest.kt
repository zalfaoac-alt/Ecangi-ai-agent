package org.ecangi.agent.e2e

import android.os.Looper
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** Measurement only, never merged: does a screen shaped like learningScreen miss its own update under the test rule? */
@RunWith(AndroidJUnit4::class)
class ComposeThreadDiagnosticTest {
    @get:Rule val compose = createComposeRule()
    @Volatile private var onMain: Boolean? = null

    @Composable private fun Shape(context: CoroutineContext, wrote: CountDownLatch) {
        val scope = rememberCoroutineScope()
        var view by remember { mutableStateOf<String?>(null) }
        val held = remember { booleanArrayOf(false) }   // not a state: it must not cause an update of its own
        LaunchedEffect(Unit) {
            scope.launch(context) {
                withContext(Dispatchers.IO) { Thread.sleep(5) }
                onMain = Looper.myLooper() == Looper.getMainLooper()
                view = "ready"
                wrote.countDown()
            }
        }
        AlertDialog(onDismissRequest = {}, confirmButton = {}, text = {
            val now = view
            if (!held[0]) { held[0] = true; wrote.await(300, TimeUnit.MILLISECONDS) }   // the dialog is still being composed
            Text(now ?: "empty")
        })
    }

    private fun shown(context: CoroutineContext): Boolean {
        compose.setContent { Shape(context, remember { CountDownLatch(1) }) }
        return runCatching {
            compose.waitUntil(5_000) { compose.onAllNodes(hasText("ready")).fetchSemanticsNodes().isNotEmpty() }
        }.isSuccess
    }

    @Test fun asTheScreenIsNow() {
        val ok = shown(EmptyCoroutineContext)
        assertEquals("resumed on main=$onMain, update shown=$ok", "true true", "$onMain $ok")
    }

    @Test fun withItsStateChangedOnTheMainThread() {
        val ok = shown(Dispatchers.Main)
        assertEquals("resumed on main=$onMain, update shown=$ok", "true true", "$onMain $ok")
    }
}
