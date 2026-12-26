package org.ecangi.agent.cleanv2.components

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.AttachedFiles
import org.ecangi.agent.cleanv2.FileIntake
import org.ecangi.agent.cleanv2.FilePickerHelper
import org.ecangi.agent.cleanv2.tr

/** The files being received now: which one, how much of it has really arrived, and a button that stops it. */
internal class IntakeState {
    var line by mutableStateOf("")
        private set
    @Volatile private var active = false

    fun stop() { active = false }

    /** Receives [uris] one after another; returns the names that arrived and one line per refused file. */
    suspend fun receive(context: Context, uris: List<Uri>): Pair<List<String>, String> = withContext(Dispatchers.IO) {
        active = true
        val names = ArrayList<String>()
        val problems = ArrayList<String>()
        try {
            uris.take(AttachedFiles.MAX).takeWhile { active }.forEach { uri ->
                try {
                    names += FilePickerHelper.receive(context, uri, { active }) { name, bytes ->
                        line = tr("يُستلم %s: %s", name, OutputFiles.size(bytes))
                    }
                } catch (e: FileIntake.Refused) {
                    problems += FileIntake.words(e.problem, FilePickerHelper.nameOf(context, uri))
                }
            }
        } finally { active = false; line = "" }
        if (uris.size > AttachedFiles.MAX) problems += tr("يمكن إرفاق 10 ملفات في الرسالة الواحدة")
        names to problems.joinToString("\n")
    }
}
