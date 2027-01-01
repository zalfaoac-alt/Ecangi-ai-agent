package org.ecangi.agent.cleanv2.voice

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import org.ecangi.agent.cleanv2.AppLanguage
import org.ecangi.agent.cleanv2.AppLock
import org.ecangi.agent.cleanv2.tr

/** Pure: what the voice line above the message box shows and offers. */
internal object VoiceBar {
    private const val BEFORE = 40
    private const val WINDOW = 110

    /** The part of the sentence around the word being heard, with that word marked (VOI-11). */
    fun caption(now: ReadingNow): AnnotatedString {
        val word = now.word?.takeIf { it.first >= 0 && it.last < now.text.length }
            ?: return AnnotatedString(now.text.take(WINDOW))
        val wanted = (word.first - BEFORE).coerceAtLeast(0)
        val start = if (wanted == 0) 0 else now.text.lastIndexOf(' ', wanted) + 1
        val end = (start + WINDOW).coerceAtLeast(word.last + 1).coerceAtMost(now.text.length)
        return buildAnnotatedString {
            append(now.text.substring(start, end))
            addStyle(SpanStyle(fontWeight = FontWeight.Bold), word.first - start, word.last + 1 - start)
        }
    }

    /** The phone screen where he can put this right; null when there is none. */
    fun repair(problem: VoiceText.Key?, sdk: Int): String? = when (problem) {
        VoiceText.Key.NO_PERMISSION -> Settings.ACTION_APPLICATION_DETAILS_SETTINGS
        VoiceText.Key.NO_VOICE, VoiceText.Key.NO_SPEAKER -> SPEAKING
        VoiceText.Key.NO_LANGUAGE, VoiceText.Key.NO_RECOGNIZER, VoiceText.Key.NO_DICTATION ->
            Settings.ACTION_VOICE_INPUT_SETTINGS
        VoiceText.Key.VOLUME_OFF -> if (sdk >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_VOLUME else null
        else -> null
    }

    fun open(context: Context, screen: String) {
        val intent = Intent(screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (screen == Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            intent.data = Uri.fromParts("package", context.packageName, null)
        runCatching { context.startActivity(intent) }
            .onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS)) } }
    }

    const val SPEAKING = "com.android.settings.TTS_SETTINGS"
}

/** Above the message box: what the microphone does, what is being read with its Stop, or what went wrong. */
@Composable
internal fun voiceBar(busy: Boolean) {
    val context = LocalContext.current
    val note by VoiceControls.message.collectAsState(Dispatchers.Main.immediate)
    val phase by VoiceControls.phase.collectAsState(Dispatchers.Main.immediate)
    val problem by VoiceControls.problem.collectAsState(Dispatchers.Main.immediate)
    val now by VoiceOutput.now.collectAsState(Dispatchers.Main.immediate)
    val talking by TalkSwitch.on.collectAsState(Dispatchers.Main.immediate)  // its panel says all this already
    LaunchedEffect(busy) { if (busy) VoiceOutput.stop() }  // a new question: the old answer is not read on top of it
    val screen = LocalLifecycleOwner.current
    DisposableEffect(screen) {  // behind the app lock nothing private is read aloud
        val away = LifecycleEventObserver { _, event ->
            val turning = (context as? Activity)?.isChangingConfigurations == true
            if (event == Lifecycle.Event.ON_STOP && !turning && AppLock.enabled(context)) VoiceOutput.stop()
        }
        screen.lifecycle.addObserver(away)
        onDispose { screen.lifecycle.removeObserver(away) }
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        now?.let { readingLine(it) }
        if (note.isNotBlank() && (!talking || problem != null)) Text(note, style = MaterialTheme.typography.labelMedium,
            color = if (problem == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(horizontal = 8.dp).testTag("eagle-voice-note")
                .semantics { liveRegion = LiveRegionMode.Polite })
        if (phase == MicPhase.LISTENING || phase == MicPhase.HEARING) levelLine()
        VoiceBar.repair(problem, Build.VERSION.SDK_INT)?.let { settings ->
            TextButton(onClick = { VoiceBar.open(context, settings) }, Modifier.testTag("eagle-voice-repair")) {
                Text(tr("افتح إعدادات الهاتف"))
            }
        }
    }
}

/** How loud he is heard; the words beside it already say that the microphone is open. */
@Composable
private fun levelLine() {
    val level by VoiceControls.level.collectAsState(Dispatchers.Main.immediate)
    LinearProgressIndicator(progress = { level },
        modifier = Modifier.width(120.dp).padding(vertical = 4.dp)
            .clearAndSetSemantics { testTag = "eagle-voice-level" })
}

@Composable
private fun readingLine(now: ReadingNow) {
    val lang = AppLanguage.current(LocalContext.current)
    Row(Modifier.fillMaxWidth().testTag("eagle-reading"), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        val head = VoiceText.text(if (now.speaking) VoiceText.Key.READING else VoiceText.Key.PREPARING, lang)
        Column(Modifier.weight(1f)) {
            Text(if (now.count > 1) "$head · ${now.place}/${now.count}" else head,
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            if (now.text.isNotEmpty()) {
                val style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content)
                // Not spoken by a screen reader: it would talk over the reading itself.
                Text(VoiceBar.caption(now),
                    Modifier.fillMaxWidth().clearAndSetSemantics { testTag = "eagle-reading-words" },
                    style = style, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        IconButton(onClick = { VoiceOutput.stop() }, Modifier.testTag("eagle-reading-stop")) {
            Icon(Icons.Default.Stop, contentDescription = VoiceText.text(VoiceText.Key.STOP_READING, lang),
                tint = MaterialTheme.colorScheme.error)
        }
    }
}
