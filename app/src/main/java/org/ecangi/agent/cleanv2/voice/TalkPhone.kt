package org.ecangi.agent.cleanv2.voice

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.ecangi.agent.cleanv2.AppLanguage
import org.ecangi.agent.cleanv2.tr

/** Whether he is in a conversation by voice now; the button in the message bar turns it on. */
internal object TalkSwitch {
    private val wanted = MutableStateFlow(false)
    val on: StateFlow<Boolean> = wanted

    fun start() { wanted.value = true }
    /** His tap, another voice button, another chat, or Eagle behind another app. */
    fun off() { wanted.value = false }
}

/** What the conversation asks of the chat it is in. */
internal class TalkChat(val send: (String) -> Boolean, val stopAnswer: () -> Unit, val keep: (String) -> Unit)

/** [Talk] on the real phone: the same microphone and the same reading voice as the two buttons, never a second one. */
internal class TalkPhone(private val context: Context, private val begun: TalkChat, private val chat: () -> TalkChat) : TalkOut {
    private val main = Handler(Looper.getMainLooper())
    private val ears = VoiceInput(context)
    private val shown = MutableStateFlow(TalkPhase.OFF)
    private val heard = MutableStateFlow("")
    private var opening = 0
    private var before = ""
    val phase: StateFlow<TalkPhase> = shown
    val words: StateFlow<String> = heard
    val talk = Talk(this, VoiceClock(SystemClock::elapsedRealtime) { wait, work -> main.postDelayed(work, wait) })

    override fun phase(phase: TalkPhase) { shown.value = phase }
    override fun words(text: String) { heard.value = text }

    override fun listen(whileReading: Boolean) {
        val mine = ++opening
        val box = VoiceTarget({ "" }, DictatedWords(),
            finished = { if (mine == opening) talk.sentence(it) },
            ended = { if (mine == opening) talk.earsClosed() }) { if (mine == opening) talk.hears(it) }
        if (!ears.start(AppLanguage.current(context), box, whileReading) && mine == opening) talk.earsClosed()
    }

    override fun closeEars() { opening++; ears.cancel() }
    override fun send(text: String) = chat().send(text)
    /** Always the chat he said them in, also when another one is already open. */
    override fun keep(text: String) = begun.keep(text)
    override fun stopAnswer() = chat().stopAnswer()

    override fun say(text: String) {
        before = ""
        val lang = AppLanguage.current(context)
        if (VoiceText.forSpeech(text).isBlank()) main.post { talk.readingOver() }
        else VoiceOutput.read(context, ID, text, lang) { VoiceControls.fail(it, lang) }
    }

    override fun hush() { if (VoiceOutput.speaking.value == ID) VoiceOutput.stop() }

    /** What is being read, as the phone tells it; null when the reading ended for whatever reason. */
    fun reads(now: ReadingNow?) {
        if (now == null) { talk.readingOver(); return }
        if (now.messageId != ID || now.text.isEmpty()) return
        talk.saying("$before ${now.text}")
        if (now.word == null) before = now.text
    }

    override fun hearsOverVoice(): Boolean = VoiceSettings.overSpeaker(context) || headphones(context)

    override fun stillWorking(minutes: Long): String =
        if (minutes == 0L) tr("أعمل على طلبك.") else tr("ما زلت أعمل على طلبك منذ %s دقائق.", minutes)

    companion object {
        /** The reading that belongs to the conversation. */
        const val ID = "talk"
        private val ON_THE_EARS = setOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_HEARING_AID)

        fun onTheEars(types: List<Int>): Boolean = types.any { it in ON_THE_EARS }

        private fun headphones(context: Context): Boolean = onTheEars(context.getSystemService(AudioManager::class.java)
            ?.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty().map { it.type })
    }
}
