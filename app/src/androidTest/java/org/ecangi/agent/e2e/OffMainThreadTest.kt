package org.ecangi.agent.e2e

import android.os.Looper
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.offMain
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicReference

/** Screen coroutines must be back on the main thread after background work, here under the same
 *  unconfined dispatcher the UI tests use (where a plain withContext(IO) may resume on the background thread). */
@RunWith(AndroidJUnit4::class)
class OffMainThreadTest {
    @get:Rule val compose = createComposeRule()

    @Test fun afterOffMainTheScreenIsWrittenOnTheMainThread() {
        val plain = AtomicReference<Boolean?>(null)
        val ok = AtomicReference<Boolean?>(null)
        val failed = AtomicReference<Boolean?>(null)
        compose.setContent {
            LaunchedEffect(Unit) {
                withContext(Dispatchers.IO) { Thread.sleep(30) }
                plain.set(Looper.myLooper() == Looper.getMainLooper())
                offMain { Thread.sleep(30) }
                ok.set(Looper.myLooper() == Looper.getMainLooper())
                try { offMain<Unit> { error("read failed") } } catch (_: IllegalStateException) {
                    failed.set(Looper.myLooper() == Looper.getMainLooper())
                }
            }
        }
        compose.waitUntil(10_000) { failed.get() != null }
        android.util.Log.i("OffMainThreadTest", "plain withContext(IO) resumed on main: ${plain.get()}")
        assertEquals("after a successful background read", true, ok.get())
        assertEquals("after a failed background read", true, failed.get())
    }
}
