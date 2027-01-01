package org.ecangi.agent.cleanv2.voice

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.Dispatchers
import org.ecangi.agent.cleanv2.AppLanguage
import org.ecangi.agent.cleanv2.components.announced
import org.ecangi.agent.cleanv2.components.why
import org.ecangi.agent.cleanv2.tr
import java.text.Normalizer
import java.util.Locale

/**
 * Pure: a spoken yes or no to one open question (owner's rule, 1 Jan 2027: his permission may be spoken). These few
 * words are not a way of guessing what he wants: they protect his yes. Only a sentence made of nothing but agreement
 * is a yes; one refusing word makes it a no; anything else decides nothing, and the card stays.
 */
internal object SpokenAnswer {
    private val YES = words("نعم ايه اي ايوه ايوا اجل موافق موافقه اوافق اكيد طبعا تمام ماشي اوكي اوكيه اوك نفذ نفذي نفذها " +
        "yes yeah yep ok okay sure approve approved agree agreed confirm confirmed oui ouais accord confirme valide")
    private val NO = words("لا لاء كلا الغ الغي الغيها وقف وقفي اوقف اوقفي بطل بلا ممنوع no nope non cancel stop deny denied never annule arrete refuse jamais pas not dont")
    /** Small words that may stand beside an agreement: "d'accord", "I agree", "go ahead" is not among them. */
    private val BESIDE = words("d i je يا ايغل ايجل eagle please merci thanks شكرا")
    private val MARKS = Regex("[\\p{Mn}\u0640]")
    private val GAPS = Regex("[^\\p{L}\\p{N}]+")

    private fun words(list: String) = list.split(' ').toSet()

    fun of(heard: String): Boolean? {
        val said = MARKS.replace(Normalizer.normalize(heard.replace("'t", "t").replace("’t", "t"), Normalizer.Form.NFKD), "")
            .lowercase(Locale.ROOT).replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ى', 'ي').replace('ة', 'ه')
            .split(GAPS).filter { it.isNotEmpty() }
        return when {
            said.any { it in NO } -> false
            said.any { it in YES } && said.all { it in YES || it in BESIDE } -> true
            else -> null
        }
    }
}

/**
 * "Say yes or no" under an open question. The microphone opens only from his tap and hears one sentence; what was
 * heard is shown. A yes counts only once the sentence is finished, so "yes, but not now" is never taken for a yes.
 * [ready] is false while a choice is missing (which account).
 */
@Composable
internal fun spokenAnswer(question: String, ready: Boolean, onAnswer: (Boolean) -> Unit) {
    val context = LocalContext.current
    val voice = remember(question) { VoiceInput(context) }
    if (!voice.available) return
    val phase by VoiceControls.phase.collectAsState(Dispatchers.Main.immediate)
    var heard by remember(question) { mutableStateOf("") }
    val answer by rememberUpdatedState(onAnswer)
    DisposableEffect(question) { onDispose { voice.cancel() } }
    fun begin() {
        heard = ""
        voice.start(AppLanguage.current(context), VoiceTarget({ "" }, DictatedWords(), finished = { sentence ->
            heard = sentence
            voice.cancel()
            SpokenAnswer.of(sentence)?.let { answer(it) }
        }) { heard = it })
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) begin() else VoiceControls.fail(VoiceText.Key.NO_PERMISSION, AppLanguage.current(context))
    }
    val open = voice.listening && phase != MicPhase.OFF
    Column {
        TextButton(enabled = ready, modifier = Modifier.testTag("eagle-spoken-answer")
            .why(tr("اختر الحساب أولاً.").takeIf { !ready }), onClick = {
            when {
                voice.listening -> voice.stop()
                VoiceInput.permitted(context) -> begin()
                else -> ask.launch(Manifest.permission.RECORD_AUDIO)
            }
        }) {
            Icon(if (open) Icons.Default.Stop else Icons.Default.Mic, contentDescription = null)
            Text(if (open) tr("أسمعك: قل نعم أو لا") else tr("أجب بصوتك: نعم أو لا"))
        }
        if (heard.isNotEmpty() && SpokenAnswer.of(heard) == null && !open)
            Text(tr("سمعت: «%s». لم أفهمها نعم أو لا، فلم يحدث شيء.", heard), Modifier.announced(),
                style = MaterialTheme.typography.bodySmall)
    }
}
