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
import androidx.compose.runtime.LaunchedEffect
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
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
    private val YES = listed(
        "نعم ايه اي ايوه ايوا اجل موافق موافقه اوافق اكيد طبعا تمام ماشي اوكي اوكيه اوك نفذ نفذي نفذها " +
        "yes yeah yep ok okay sure approve approved agree agreed confirm confirmed oui ouais accord confirme valide")
    private val NO = listed("لا لاء كلا الغ الغي الغيها وقف وقفي اوقف اوقفي بطل بلا ممنوع no nope non cancel stop " +
        "deny denied never annule arrete refuse jamais pas not dont")
    /** What asks Eagle to be quiet while it speaks. */
    val SILENCE = listed("وقف وقفي اوقف اوقفي بطل اسكت اسكتي خلص خلصنا كفي كفايه يكفي stop enough quiet arrete " +
        "assez silence")
    /** Small words that may stand beside an agreement: "d'accord", "I agree", "go ahead" is not among them. */
    private val BESIDE = listed("d i je يا ايغل ايجل eagle please merci thanks شكرا")
    private val MARKS = Regex("[\\p{Mn}\u0640]")
    private val GAPS = Regex("[^\\p{L}\\p{N}]+")

    private fun listed(list: String) = list.split(' ').toSet()

    /** Only that, and nothing to answer. */
    fun asksForSilence(heard: String): Boolean =
        words(heard).let { said -> said.any { it in SILENCE } && said.all { it in SILENCE || it in BESIDE } }

    /** The words as they are compared: no vowel marks, and letters that are written in several ways made one. */
    fun words(heard: String): List<String> =
        MARKS.replace(Normalizer.normalize(heard.replace("'t", "t").replace("’t", "t"), Normalizer.Form.NFKD), "")
            .lowercase(Locale.ROOT).replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ى', 'ي').replace(
                'ة', 'ه')
            .split(GAPS).filter { it.isNotEmpty() }

    fun of(heard: String): Boolean? {
        val said = words(heard)
        return when {
            said.any { it in NO } -> false
            said.any { it in YES } && said.all { it in YES || it in BESIDE } -> true
            else -> null
        }
    }
}

private const val ROOM_MS = 600L

/**
 * "Say yes or no" under an open question. The microphone opens only from his tap and hears one sentence; what was
 * heard is shown. A yes counts only once the sentence is finished, so "yes, but not now" is never taken for a yes.
 * [ready] is false while a choice is missing (which account). In a conversation by voice [aloud], all that the card
 * shows, is read to him first, and then the microphone opens by itself: he started the conversation with his own tap.
 */
@Composable
internal fun spokenAnswer(question: String, ready: Boolean, aloud: String = "", onAnswer: (Boolean) -> Unit) {
    val context = LocalContext.current
    val voice = remember(question) { VoiceInput(context) }
    if (!voice.available) return
    val phase by VoiceControls.phase.collectAsState(Dispatchers.Main.immediate)
    var heard by remember(question) { mutableStateOf("") }
    val answer by rememberUpdatedState(onAnswer)
    DisposableEffect(question) { onDispose { voice.cancel()
        if (VoiceOutput.speaking.value == question) VoiceOutput.stop() } }
    fun begin() {
        heard = ""
        voice.start(AppLanguage.current(context), VoiceTarget({ "" }, DictatedWords(), finished = { sentence ->
            heard = sentence
            val said = SpokenAnswer.of(sentence)
            // in a conversation it goes on listening for a yes or a no
            if (said != null || !TalkSwitch.on.value) voice.cancel()
            said?.let { answer(it) }
        }) { heard = it })
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) begin() else VoiceControls.fail(VoiceText.Key.NO_PERMISSION, AppLanguage.current(context))
    }
    LaunchedEffect(question, ready) {
        if (!ready || aloud.isBlank() || !TalkSwitch.on.value || !VoiceInput.permitted(context)) return@LaunchedEffect
        VoiceOutput.read(context, question, aloud, AppLanguage.current(context)) {
            VoiceControls.fail(it, AppLanguage.current(context)) }
        VoiceOutput.speaking.first { it != question }
        delay(ROOM_MS)  // the last word of the reading must never be heard as his yes
        if (!voice.listening && TalkSwitch.on.value) begin()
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
            spokenLabel(open)
        }
        val unclear = heard.isNotEmpty() && SpokenAnswer.of(heard) == null
        if (unclear && !open)
            Text(tr("سمعت: «%s». لم أفهمها نعم أو لا، فلم يحدث شيء.", heard), Modifier.announced(),
                style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun spokenLabel(open: Boolean) {
    Icon(if (open) Icons.Default.Stop else Icons.Default.Mic, contentDescription = null)
    Text(if (open) tr("أسمعك: قل نعم أو لا") else tr("أجب بصوتك: نعم أو لا"))
}
