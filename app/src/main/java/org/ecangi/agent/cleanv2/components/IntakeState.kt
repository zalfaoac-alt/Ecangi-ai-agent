package org.ecangi.agent.cleanv2.components

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.AttachedFiles
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.FileIntake
import org.ecangi.agent.cleanv2.FilePickerHelper
import org.ecangi.agent.cleanv2.tr

/** The files being received now: which one, how much of it has really arrived, and a button that stops it. */
internal class IntakeState {
    var line by mutableStateOf("")
        private set
    val receiving: Boolean get() = line.isNotEmpty()

    private class Round {
        val stopped = CompletableDeferred<Unit>()
        val intake = FilePickerHelper.Intake()
        fun stop() { stopped.complete(Unit); intake.stop() }
    }
    @Volatile private var round: Round? = null
    private val oneAtATime = Mutex()

    fun stop() { round?.stop() }

    /** Words of a worker that was already given up never come back on the screen. */
    @Synchronized private fun say(intake: FilePickerHelper.Intake, words: String) {
        if (round?.intake === intake && intake.active) line = words
    }

    /**
     * Receives [uris] one after another; returns the names that arrived and one line per refused file. [room] is how
     * many more files the message can take.
     */
    suspend fun receive(context: Context, uris: List<Uri>, room: Int = AttachedFiles.MAX): Pair<List<String>, String> =
        withContext(Dispatchers.IO) {
            oneAtATime.withLock {
                all(uris.take(room), { org.ecangi.agent.cleanv2.pickedFileName(context, it) }, { discard(context, it, emptyList()) }) { uri, intake ->
                    FilePickerHelper.receive(context, uri, intake) { name, got, whole ->
                        say(intake, progress(name, got, whole))
                    }
                }
            }.let { (names, problems) ->
                val left = if (uris.size > room) listOf(tr("يمكن إرفاق 10 ملفات في الرسالة الواحدة")) else emptyList()
                names to (problems + left).joinToString("\n")
            }
        }

    /**
     * Each file is taken by a worker of its own, so Stop ends the wait at once even when the app that holds the file
     * does not answer; whatever such a worker still brings is thrown away.
     */
    internal suspend fun <T> all(
        files: List<T>, nameOf: (T) -> String, throwAway: (String) -> Unit, take: (T, FilePickerHelper.Intake) -> String
    ): Pair<List<String>, List<String>> {
        val names = ArrayList<String>()
        val problems = ArrayList<String>()
        val mine = Round().also { round = it }
        try {
            for (file in files) {
                line = tr("يُستلم الملف…")
                val work = OUTSIDE.async { runCatching { take(file, mine.intake) } }
                var end: Result<String>? = null
                try {
                    end = select { mine.stopped.onAwait { null }; work.onAwait { it } }.takeUnless { mine.stopped.isCompleted }
                } finally {
                    if (end == null) { mine.stop(); OUTSIDE.launch { work.await().onSuccess(throwAway) } }
                }
                if (end == null) { problems += tr("أُوقف استلام الملفات"); break }
                end.onSuccess { names += it }.onFailure { problem ->
                    val reason = (problem as? FileIntake.Refused)?.problem ?: FileIntake.Problem.UNREADABLE
                    problems += FileIntake.words(reason, nameOf(file))
                }
            }
        } catch (e: CancellationException) {
            names.forEach(throwAway)   // the screen that asked is gone: nothing half-taken stays
            throw e
        } finally { synchronized(this) { round = null; line = "" } }
        return names to problems
    }

    companion object {
        /** Workers that may outlive the screen that started them (only until their file answers). */
        private val OUTSIDE = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** «report.pdf: 1.2 MB من 3.4 MB»; without the second number when the other app did not say it. */
        fun progress(name: String, got: Long, whole: Long?): String =
            if (whole == null || whole < got) tr("يُستلم %s: %s", name, OutputFiles.size(got))
            else tr("يُستلم %s: %s من %s", name, OutputFiles.size(got), OutputFiles.size(whole))

        /** A file he took off before sending does not stay on the phone; one that belongs to any message does. */
        fun discard(context: Context, name: String, chats: List<ChatSession>) {
            if (chats.any { chat -> chat.everyMessage.any { name in it.attachments } }) return
            if (FilePickerHelper.safeFileName(name) != name) return
            val folder = File(context.filesDir, "documents").canonicalFile
            File(folder, name).canonicalFile.takeIf { it.parentFile == folder && it.isFile }?.delete()
        }
    }
}

/** One line above the message box while files arrive. */
@Composable
internal fun intakeBar(state: IntakeState) {
    if (state.line.isBlank()) return
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).testTag("eagle-intake"),
        verticalAlignment = Alignment.CenterVertically) {
        Text(state.line, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = state::stop) { Text(tr("إيقاف")) }
    }
}
