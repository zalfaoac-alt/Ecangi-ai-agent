package org.ecangi.agent.cleanv2

import android.app.Activity
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.perf.PaceWatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Reads the saved chats away from the screen's thread. A usual history is there before the first picture is drawn; a
 * very long one, or a slow phone, shows an opening line meanwhile instead of a window that does not answer.
 */
internal class ChatOpening(read: () -> List<ChatSession>) {
    private val task = FutureTask(read)

    init { Thread(task, "eagle-chats").start() }

    /** The chats when they are ready within [ms]; null when they need longer. */
    fun within(ms: Long): List<ChatSession>? = try { result(ms) } catch (_: TimeoutException) { null }

    fun wait(): List<ChatSession> = result(null)

    private fun result(ms: Long?): List<ChatSession> = try {
        if (ms == null) task.get() else task.get(ms, TimeUnit.MILLISECONDS)
    } catch (e: ExecutionException) {
        throw e.cause ?: e   // as if it had been read here: never an empty history in place of an error
    }

    companion object {
        /** Under what a person notices as waiting, and far under what Android calls a freeze. */
        const val BRIEF_MS = 300L
        const val TAG = "eagle-opening"

        fun of(context: Context) = ChatOpening { ChatHistoryManager.loadSessions(context) }
    }
}

@Composable
fun CleanChatScreen() {
    val context = LocalContext.current
    val opening = remember(context) { ChatOpening.of(context.applicationContext) }
    var chats by remember(opening) { mutableStateOf(opening.within(ChatOpening.BRIEF_MS)) }
    chats?.let { ready ->
        CleanChatScreen(ready)
        LaunchedEffect(Unit) { withFrameNanos { }; (context as? Activity)?.let(PaceWatch::usable) }
        return
    }
    LaunchedEffect(opening) { chats = withContext(Dispatchers.IO) { opening.wait() } }
    Surface(Modifier.fillMaxSize().testTag(ChatOpening.TAG)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(tr("أفتح محادثاتك…"), style = MaterialTheme.typography.bodyLarge)
        }
    }
}
