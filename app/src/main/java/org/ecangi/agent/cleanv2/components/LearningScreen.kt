package org.ecangi.agent.cleanv2.components

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.MemoryProvider
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.ecangi.agent.iaaa.learning.ExperienceObserver
import org.ecangi.agent.iaaa.learning.ExperienceStore
import org.ecangi.agent.iaaa.learning.LearningReview
import java.io.File

private const val MAX_HEIGHT = 520

object TapTrace { val lines = java.util.concurrent.ConcurrentLinkedQueue<String>()
    fun add(s: String) { lines += "${System.nanoTime() / 1000 % 100000000}us ${Thread.currentThread().name}: $s" } }

/** What Eagle learned and what it suggests: the owner approves, refuses, confirms or drops each one. */
@Composable
internal fun learningScreen(onDismiss: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val text = LearningText.of(LocalConfiguration.current)
    // What the screen shows changes on the main thread only: a result written from another thread while the screen is
    // being drawn for the first time can be lost.
    val scope = rememberCoroutineScope { Dispatchers.Main.immediate }
    var view by remember { mutableStateOf<LearningReview.View?>(null) }
    var notice by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    fun act(block: suspend (LearningReview, ExperienceStore) -> Boolean) {
        TapTrace.add("act busy=$busy"); if (busy) return
        busy = true
        scope.launch {
            try {
                val (done, fresh) = withContext(Dispatchers.IO) { change(context, block) }
                TapTrace.add("back done=$done suggestions=${fresh.suggestions.map { it.id }} requests=${fresh.requests}"); view = fresh
                notice = if (done) "" else text.stale
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                TapTrace.add("failed $e ${e.cause} ${e.stackTrace.take(6)}")
                notice = text.failed
            } finally {
                busy = false; TapTrace.add("free")
            }
        }
    }
    LaunchedEffect(Unit) { act { _, _ -> true } }
    AlertDialog(
        modifier = Modifier.testTag("learning-screen"),
        onDismissRequest = onDismiss,
        title = { Text(text.title) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = MAX_HEIGHT.dp).verticalScroll(rememberScrollState())) {
                if (notice.isNotEmpty()) Text(notice, color = MaterialTheme.colorScheme.error)
                view?.let { learningBody(it, text, !busy, { confirmClear = true }) { block -> act(block) } }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(text.close) } }
    )
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        text = { Text(text.clearAsk) },
        confirmButton = {
            TextButton(onClick = {
                confirmClear = false
                act { _, _ -> ExperienceObserver.forget(context); true }
            }) { Text(text.clear) }
        },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(text.cancel) } }
    )
}

/** One change on his order, then the list as it really is now. It waits for a running restore to end. */
private suspend fun change(context: Context, block: suspend (LearningReview, ExperienceStore) -> Boolean):
    Pair<Boolean, LearningReview.View> {
    val changed = MemoryBackup.changeMemory(context, null) {
        val store = ExperienceObserver.store(context)
        val review = LearningReview(store, MemoryProvider.getOrInit { File(context.filesDir, "sovereign_memory.json") })
        val done = block(review, store)
        done to review.view()
    }
    return checkNotNull(changed) { "memory restore in progress" }
}

private typealias Change = suspend (LearningReview, ExperienceStore) -> Boolean

@Composable
private fun learningBody(view: LearningReview.View, text: LearningText, enabled: Boolean, onClear: () -> Unit,
                         act: (Change) -> Unit) {
    Text(text.progress(view.progress), style = MaterialTheme.typography.bodyMedium)
    Text(text.requests(view.requests), style = MaterialTheme.typography.bodySmall)
    heading(text.suggestions)
    if (view.suggestions.isEmpty()) Text(text.noSuggestions, style = MaterialTheme.typography.bodySmall)
    view.suggestions.forEach { s ->
        Text(text.suggestion(s), Modifier.testTag("learning-${s.id}"))
        Row {
            TextButton({ act { review, _ -> review.approve(s.id) } }, Modifier.testTag("approve-${s.id}"), enabled) {
                Text(text.approve)
            }
            TextButton({ act { review, _ -> review.reject(s.id) } }, Modifier.testTag("reject-${s.id}"), enabled) {
                Text(text.reject)
            }
        }
    }
    if (view.guesses.isNotEmpty()) heading(text.guesses)
    view.guesses.forEach { g ->
        Text(g.text)
        Row {
            TextButton({ act { review, _ -> review.confirm(g.key) } }, enabled = enabled) { Text(text.confirm) }
            TextButton({ act { review, _ -> review.drop(g.key) } }, enabled = enabled) { Text(text.drop) }
        }
    }
    heading(text.rules)
    if (view.rules.isEmpty()) Text(text.noRules, style = MaterialTheme.typography.bodySmall)
    view.rules.forEach { r ->
        Text(text.rule(r.origin, r.text))
        TextButton({ act { review, _ -> review.drop(r.key) } }, Modifier.testTag("drop-${r.key}"), enabled) {
            Text(text.drop)
        }
    }
    HorizontalDivider()
    Text(text.safety, style = MaterialTheme.typography.bodySmall)
    if (view.refused > 0) TextButton({ act { _, store -> store.reopenRejected() > 0 } }, enabled = enabled) {
        Text(text.refused(view.refused))
    }
    if (view.requests > 0) TextButton(onClear, enabled = enabled) { Text(text.clear) }
}

@Composable
private fun heading(label: String) {
    HorizontalDivider()
    Text(label, style = MaterialTheme.typography.titleSmall)
}
