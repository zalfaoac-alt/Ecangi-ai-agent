package org.ecangi.agent.cleanv2.dock

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.ecangi.agent.cleanv2.voice.VoiceText

internal class DockActions(
    val send: () -> Unit, val stop: () -> Unit, val close: () -> Unit,
    val decide: (Boolean) -> Unit, val typing: () -> Unit, val mic: () -> Unit
)

internal class DockViews(
    val root: LinearLayout, val status: TextView, val answer: TextView,
    val approvalBox: LinearLayout, val approvalText: TextView, val input: EditText
)

internal object DockStyle {
    const val BLUE = "#1565C0"
    const val RED = "#C62828"
    const val GRAY = "#757575"
    const val PAD = 10
    const val PAD_BIG = 14
    const val CORNER = 16
    const val ELEVATION = 8
    const val ANSWER_MAX = 160
    /** What a finger finds, and how much of it the drawn circle leaves free on each side. */
    const val BUTTON = 48
    const val INSET = 4
    const val SMALL_TEXT = 12f
    const val TEXT = 15f
    const val BUTTON_TEXT = 14f
    const val SYMBOL_TEXT = 18f
    const val MAX_LINES = 3
}

internal fun px(context: Context, dp: Int) = (dp * context.resources.displayMetrics.density).toInt()

internal fun buildDockViews(context: Context, lang: String, actions: DockActions): DockViews {
    val status = TextView(context).apply {
        textSize = DockStyle.SMALL_TEXT; setTextColor(Color.parseColor(DockStyle.BLUE)); visibility = View.GONE
    }
    val answer = TextView(context).apply {
        textSize = DockStyle.TEXT; setTextColor(Color.BLACK); setTextIsSelectable(true)
    }
    val scroll = ScrollView(context).apply {
        addView(answer)
        val height = px(context, DockStyle.ANSWER_MAX)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, height)
        visibility = View.GONE
    }
    val approvalText = TextView(context).apply { textSize = DockStyle.BUTTON_TEXT; setTextColor(Color.BLACK) }
    val approvalBox = approvalBox(context, lang, approvalText, actions)
    val input = inputField(context, lang, actions)
    val row = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(input)
        addView(dockRound(context, "🎤", DockStyle.GRAY) { actions.mic() }.also {
            it.contentDescription = VoiceText.text(VoiceText.Key.MIC, lang)
        })
        addView(dockRound(context, "➤", DockStyle.BLUE) { actions.send() }.also {
            it.contentDescription = EagleDockText.text(EagleDockText.Key.SEND_DESC, lang)
        })
        addView(dockRound(context, "■", DockStyle.RED) { actions.stop() }.also {
            it.contentDescription = EagleDockText.text(EagleDockText.Key.STOP_DESC, lang)
        })
        addView(dockRound(context, "✕", DockStyle.GRAY) { actions.close() }.also {
            it.contentDescription = EagleDockText.text(EagleDockText.Key.CLOSE_DESC, lang)
        })
    }
    val pad = px(context, DockStyle.PAD)
    val corner = px(context, DockStyle.CORNER).toFloat()
    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(pad, pad, pad, pad)
        background = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadii = floatArrayOf(corner, corner, corner, corner, 0f, 0f, 0f, 0f)
        }
        elevation = px(context, DockStyle.ELEVATION).toFloat()
        addView(status); addView(scroll); addView(approvalBox); addView(row)
    }
    return DockViews(root, status, answer, approvalBox, approvalText, input)
}

private fun approvalBox(context: Context, lang: String, text: TextView, actions: DockActions) =
    LinearLayout(context).apply {
    orientation = LinearLayout.VERTICAL
    visibility = View.GONE
    addView(text)
    addView(LinearLayout(context).apply {
        addView(dockButton(context, EagleDockText.text(EagleDockText.Key.APPROVE, lang)) { actions.decide(true) })
        addView(dockButton(context, EagleDockText.text(EagleDockText.Key.DENY, lang)) { actions.decide(false) })
    })
}

private fun inputField(context: Context, lang: String, actions: DockActions) = EditText(context).apply {
    hint = EagleDockText.text(EagleDockText.Key.HINT, lang)
    textSize = DockStyle.TEXT
    maxLines = DockStyle.MAX_LINES
    imeOptions = EditorInfo.IME_ACTION_SEND
    setSingleLine(false)
    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    setOnTouchListener { _, event ->
        if (event.action == MotionEvent.ACTION_DOWN) actions.typing()
        false
    }
    setOnEditorActionListener { _, action, _ ->
        val isSend = action == EditorInfo.IME_ACTION_SEND
        if (isSend) actions.send()
        isSend
    }
}

internal fun dockButton(context: Context, label: String, onClick: () -> Unit) = TextView(context).apply {
    text = label; textSize = DockStyle.BUTTON_TEXT; setTextColor(Color.parseColor(DockStyle.BLUE))
    val h = px(context, DockStyle.PAD_BIG)
    val w = px(context, DockStyle.PAD)
    setPadding(h, w, h, w)
    setOnClickListener { onClick() }
}

private fun dockRound(context: Context, symbol: String, color: String, onClick: () -> Unit) =
    TextView(context).apply {
    text = symbol; textSize = DockStyle.SYMBOL_TEXT; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
    val size = px(context, DockStyle.BUTTON)
    layoutParams = LinearLayout.LayoutParams(size, size)
    val circle = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor(color)) }
    background = android.graphics.drawable.InsetDrawable(circle, px(context, DockStyle.INSET))
    setOnClickListener { onClick() }
}
