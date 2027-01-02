package org.ecangi.agent.cleanv2.voice

import org.ecangi.agent.cleanv2.components.announced
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.ecangi.agent.cleanv2.AppLanguage
import org.ecangi.agent.cleanv2.components.voiceName
import org.ecangi.agent.cleanv2.tr

/** Pure: what the voice choices are called. */
internal object VoiceDialog {
    /** Engines name voices with codes that mean nothing to him, so he sees a number and hears the voice. */
    fun voice(place: Int): String = if (place == 0) tr("صوت الهاتف") else tr("صوت %s", place)

    fun dictation(language: String?): String =
        if (language == null) tr("لغة Eagle") else AppLanguage.label(language)

    fun speed(rate: Float): String = "×" + rate.toString().removeSuffix(".0")

    /** Said only when the phone gave its list and the language is not on it. */
    fun unknown(language: String, known: List<String>): String? =
        if (SpeechLanguages.understands(VoiceText.recognitionTag(language), known)) null
        else tr("خدمة الكلام في هاتفك لا تذكر هذه اللغة: %s", AppLanguage.label(language))
}

/** Every voice choice in one place: who reads, how fast, which language he dictates in, and what may be stored. */
@Composable
internal fun voiceDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    DisposableEffect(Unit) { onDispose { VoiceOutput.stop() } }
    AlertDialog(onDismissRequest = onClose, title = { Text(tr("الصوت والإملاء")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).testTag("voice-dialog"), Arrangement.spacedBy(8.dp)) {
                readingChoices(context)
                dictationChoices(context)
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(tr("إغلاق")) } })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun readingChoices(context: Context) {
    var language by remember { mutableStateOf(AppLanguage.current(context)) }
    var names by remember { mutableStateOf(emptyList<String>()) }
    var chosen by remember { mutableStateOf<String?>(null) }
    var rate by remember { mutableFloatStateOf(VoiceOutput.rate(context)) }
    LaunchedEffect(language) {
        chosen = VoiceChoice.saved(context, language)
        VoiceOutput.engine.with(context) { tts ->
            names = VoiceChoice.local(runCatching { tts?.voices }.getOrNull(), language)
        }
    }
    title(tr("صوت القراءة: %s", voiceName(VoiceChoice.place(names, chosen), names.size)))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AppLanguage.ORDER.forEach { tag ->
            choice(AppLanguage.label(tag), tag == language, "voice-lang-$tag") { language = tag }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        (listOf(null) + names).forEachIndexed { place, name ->
            choice(VoiceDialog.voice(place), VoiceChoice.place(names, chosen) == place, "voice-$place") {
                chosen = name
                VoiceChoice.save(context, language, name)
                VoiceOutput.sample(context, language)
            }
        }
    }
    TextButton(onClick = { VoiceBar.open(context, VoiceBar.SPEAKING) }) {
        Text(tr("ثبّت أصواتاً أخرى من إعدادات الهاتف"))
    }
    title(VoiceText.text(VoiceText.Key.SPEED, AppLanguage.current(context)))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        VoiceText.RATES.forEach { value ->
            choice(VoiceDialog.speed(value), value == rate, "voice-speed-$value") {
                rate = value
                VoiceOutput.setRate(context, value)
                if (VoiceOutput.now.value == null) VoiceOutput.sample(context, language)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun dictationChoices(context: Context) {
    var language by remember { mutableStateOf(VoiceSettings.chosenLanguage(context)) }
    var known by remember { mutableStateOf(SpeechLanguages.known) }
    var keep by remember { mutableStateOf(VoiceSettings.keepsDrafts(context)) }
    var over by remember { mutableStateOf(VoiceSettings.overSpeaker(context)) }
    LaunchedEffect(Unit) { SpeechLanguages.ask(context) { known = it } }
    title(tr("لغة الإملاء"))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        (listOf(null) + AppLanguage.ORDER).forEach { tag ->
            choice(VoiceDialog.dictation(tag), tag == language, "dictation-${tag ?: "eagle"}") {
                language = tag
                VoiceSettings.setLanguage(context, tag)
            }
        }
    }
    VoiceDialog.unknown(language ?: AppLanguage.current(context), known)
        ?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.announced()) }
    title(tr("الحديث المتواصل"))
    Row(Modifier.fillMaxWidth().testTag("voice-over-speaker").toggleable(over, role = Role.Switch) {
        over = it
        VoiceSettings.setOverSpeaker(context, it)
    }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text(tr("قاطع Eagle بصوتك ولو كان يتكلّم من مكبّر الهاتف"), Modifier.weight(1f))
        Switch(checked = over, onCheckedChange = null)
    }
    Text(tr("مع سماعة الأذن تستطيع مقاطعته بصوتك دائماً. ومن مكبّر الهاتف قد يسمع نفسه أحياناً. اللمسة تقاطعه في كل حال."),
        style = MaterialTheme.typography.bodySmall)
    title(tr("خصوصية الإملاء"))
    Row(Modifier.fillMaxWidth().testTag("voice-keep").toggleable(keep, role = Role.Switch) {
        keep = it
        VoiceSettings.setKeepsDrafts(context, it)
    }, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text(tr("احفظ ما أمليته قبل إرساله"), Modifier.weight(1f))
        Switch(checked = keep, onCheckedChange = null)
    }
    Text(tr("لا يُحفظ صوتك أبداً. يفتح الميكروفون بضغطتك فقط، ويُغلق عندما تضغط ثانية أو تترك الشاشة. وفي الحديث المتواصل يبقى يعمل دوراً بعد دور حتى تنهيه."),
        style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun title(text: String) =
    Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)

@Composable
private fun choice(label: String, selected: Boolean, tag: String, onClick: () -> Unit) =
    FilterChip(selected = selected, onClick = onClick, label = { Text(label) }, modifier = Modifier.testTag(tag))
