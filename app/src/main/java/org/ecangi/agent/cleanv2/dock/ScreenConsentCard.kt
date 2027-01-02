package org.ecangi.agent.cleanv2.dock

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.ecangi.agent.cleanv2.AppLanguage
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.cleanv2.voice.DictatedWords
import org.ecangi.agent.cleanv2.voice.SpokenAnswer
import org.ecangi.agent.cleanv2.voice.VoiceInput
import org.ecangi.agent.cleanv2.voice.VoiceTarget
import org.ecangi.agent.iaaa.screen.ScreenAct

/** Pure: exactly what he is asked, in full, and what it may lead to. */
internal object ScreenConsentText {
    fun question(act: ScreenAct, app: String): String = when (act.kind) {
        ScreenAct.Kind.ENTER -> tr("هل أعمل داخل «%s» في هذا الطلب؟", app)
        ScreenAct.Kind.TAP -> if (act.words.isBlank()) tr("هل أضغط زراً بلا اسم في «%s»؟", app)
            else tr("هل أضغط «%s» في «%s»؟", act.words, app)
        ScreenAct.Kind.TYPE -> tr("هل أكتب هذا في «%s»؟", app) + "\n" + act.words
    }

    fun warning(act: ScreenAct): String = when {
        act.kind == ScreenAct.Kind.ENTER ->
            tr("ما يظهر على شاشته يقرأه خادم النموذج، بعد إخفاء كلمات السر وأرقام البطاقات. وكل ضغطة أو كتابة فيه سأسألك عنها وحدها.")
        act.kind == ScreenAct.Kind.TYPE -> tr("هذا تطبيق مالي. راجع النص قبل الموافقة.")
        act.money -> tr("قد تحرّك هذه الضغطة مالك، ولا رجعة عنها بعد التنفيذ.")
        else -> tr("قد ترسل هذه الضغطة شيئاً أو تحذفه أو تؤكده، ولا رجعة عنها بعد التنفيذ.")
    }
}

/**
 * The question over the app he is looking at, answered by touch or by voice. It waits two minutes; no answer is not a
 * yes. The card is gone from the screen before Eagle presses anything, and a touch through another window is ignored.
 */
internal class ScreenConsentCard(private val context: Context) {
    private companion object {
        const val WAIT_MS = 120_000L
        const val GONE_MS = 250L
        const val MAX_TEXT = 220
    }

    private val one = Mutex()
    private val windows = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    suspend fun ask(act: ScreenAct): Boolean? = one.withLock {
        withContext(Dispatchers.Main.immediate) {
            val answer = CompletableDeferred<Boolean>()
            val voice = VoiceInput(context)
            val card = card(act, voice) { answer.complete(it) }
            if (runCatching { windows.addView(card, params()) }.isFailure) return@withContext null
            val said = try { withTimeoutOrNull(WAIT_MS) { answer.await() } } finally {
                voice.cancel()
                runCatching { windows.removeViewImmediate(card) }
                withContext(NonCancellable) { delay(GONE_MS) }
            }
            said
        }
    }

    private fun appName(packageName: String): String = runCatching {
        context.packageManager.run { getApplicationLabel(getApplicationInfo(packageName, 0)).toString() }
    }.getOrDefault(packageName)

    private fun params() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT).apply { gravity = Gravity.BOTTOM }

    private fun line(text: String, size: Float, color: Int = Color.BLACK) = TextView(context).apply {
        this.text = text; textSize = size; setTextColor(color); textDirection = View.TEXT_DIRECTION_LOCALE
    }

    private fun card(act: ScreenAct, voice: VoiceInput, decide: (Boolean) -> Unit): View {
        val pad = px(context, DockStyle.PAD)
        val heard = line("", DockStyle.SMALL_TEXT).apply { visibility = View.GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        val question = line(ScreenConsentText.question(act, appName(act.app)), DockStyle.TEXT)
        val words = ScrollView(context).apply {
            addView(question)
            if (question.text.length > MAX_TEXT)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    px(context, DockStyle.ANSWER_MAX))
        }
        val buttons = LinearLayout(context).apply {
            addView(dockButton(context, tr("نعم")) { decide(true) })
            addView(dockButton(context, tr("لا")) { decide(false) })
            if (voice.available && VoiceInput.permitted(context))
                addView(dockButton(context, tr("أجب بصوتك: نعم أو لا")) { listen(voice, heard, decide) })
            for (i in 0 until childCount) getChildAt(i).filterTouchesWhenObscured = true
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad); filterTouchesWhenObscured = true
            layoutDirection = View.LAYOUT_DIRECTION_LOCALE
            background = GradientDrawable().apply { setColor(Color.WHITE)
                cornerRadius = px(context, DockStyle.CORNER).toFloat() }
            addView(line(tr("Eagle يطلب إذنك"), DockStyle.SMALL_TEXT, Color.parseColor(DockStyle.BLUE)))
            addView(words); addView(line(ScreenConsentText.warning(act), DockStyle.SMALL_TEXT)); addView(heard)
            addView(buttons)
        }
    }

    private fun listen(voice: VoiceInput, heard: TextView, decide: (Boolean) -> Unit) {
        if (voice.listening) { voice.stop(); return }
        heard.visibility = View.VISIBLE; heard.text = tr("أسمعك: قل نعم أو لا")
        voice.start(AppLanguage.current(context), VoiceTarget({ "" }, DictatedWords(), finished = { sentence ->
            voice.cancel()
            when (val said = SpokenAnswer.of(sentence)) {
                null -> heard.text = tr("سمعت: «%s». لم أفهمها نعم أو لا، فلم يحدث شيء.", sentence)
                else -> decide(said)
            }
        }) { heard.text = it })
    }
}
