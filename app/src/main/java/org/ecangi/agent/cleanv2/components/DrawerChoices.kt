package org.ecangi.agent.cleanv2.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.cleanv2.voice.VoiceOutput

/** What the menu says about the reading voice: its place among the installed ones, or the phone's own. */
internal fun voiceName(place: Int, count: Int): String = when {
    count == 0 -> tr("لا أصوات أخرى مثبّتة لهذه اللغة")
    place == 0 -> tr("صوت الهاتف")
    else -> "$place/$count"
}

/** One tap: the next installed voice, heard at once. */
@Composable
internal fun voiceEntry(language: String) {
    val context = LocalContext.current
    var voice by remember { mutableStateOf(tr("صوت الهاتف")) }
    NavigationDrawerItem(
        label = { Text(tr("صوت القراءة: %s", voice)) },
        icon = { Icon(Icons.Default.RecordVoiceOver, contentDescription = null) },
        selected = false, modifier = Modifier.testTag("drawer-voice"),
        onClick = { VoiceOutput.cycleVoice(context, language, tr("مرحباً، هكذا سأقرأ لك.")) { place, count ->
            voice = voiceName(place, count)
        } })
}

/** One tap: like the phone, light, dark. */
@Composable
internal fun themeEntry() {
    val context = LocalContext.current
    NavigationDrawerItem(
        label = { Text(ThemeChoice.title(ThemeChoice.mode)) },
        icon = { Icon(Icons.Default.Contrast, contentDescription = null) },
        selected = false, modifier = Modifier.testTag("drawer-theme"),
        onClick = { ThemeChoice.set(context, ThemeChoice.next(ThemeChoice.mode)) })
}
