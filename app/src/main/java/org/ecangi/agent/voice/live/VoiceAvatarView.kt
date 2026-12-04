package org.ecangi.agent.voice.live

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/** Hand-drawn, offline character. Nothing here reads audio, triggers speech or acts on an approval. */
internal class VoiceAvatarView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val box = RectF()
    private var avatar = VoiceAvatar.EAGLE
    private var moment = AvatarMoment.IDLE
    private var changed = SystemClock.uptimeMillis()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        render(avatar, moment)
    }

    fun render(character: VoiceAvatar, status: AvatarMoment) {
        if (character == avatar && status == moment && contentDescription != null) return
        avatar = character
        moment = status
        contentDescription = accessibleAvatarLabel(character, status)
        changed = SystemClock.uptimeMillis()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scale = min(width, height) / 64f
        if (scale <= 0f) return
        val delta = SystemClock.uptimeMillis() - changed
        val moving = moment.animate && ValueAnimator.areAnimatorsEnabled()
        val t = if (moving) sin(delta / 1600.0 * 2 * PI).toFloat() else 0f
        val mishka = avatar == VoiceAvatar.MISHKA
        val leo = avatar == VoiceAvatar.LEO
        val hair = if (mishka) 0xff48233f.toInt() else 0xff4c3725.toInt()
        val accent = if (mishka) 0xffab377e.toInt() else 0xff12768a.toInt()
        val saved = canvas.save()
        canvas.translate((width - 64f * scale) / 2f, (height - 64f * scale) / 2f)
        canvas.scale(scale, scale)
        circle(canvas, 32f, 32f, 27f, if (mishka) 0xffffe5f3.toInt() else 0xffe0f7f8.toInt())
        canvas.save()
        canvas.translate(0f, t * 1.8f)
        if (mishka || leo) {
            oval(canvas, 16f, 34f, 48f, 54f, accent)
            if (mishka) {
                circle(canvas, 18f, 23f, 7f, hair)
                circle(canvas, 46f, 23f, 7f, hair)
                oval(canvas, 14f, 12f, 50f, 46f, hair)
            } else {
                oval(canvas, 17f, 12f, 46f, 42f, hair)
                triangle(canvas, 29f, 17f, 42f, 10f, 47f, 24f, hair)
            }
            oval(canvas, 19f, 19f, 45f, 46f, if (mishka) 0xffe5a272.toInt() else 0xffefb087.toInt())
            triangle(canvas, 18f, 29f, 29f, 17f, 22f, 18f, hair)
            if (mishka) circle(canvas, 43f, 19f, 3.5f, accent)
            circle(canvas, 27f, 31f, 1.4f, INK)
            circle(canvas, 37f, 31f, 1.4f, INK)
            if (moment == AvatarMoment.SPEAKING) oval(canvas, 28.8f, 36f, 35.2f, 40f + (t + 1) * 1.5f, INK)
            else {
                paint.color = INK; paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.4f
                canvas.drawArc(28f, 34f, 36f, 40f, 18f, 144f, false, paint)
                paint.style = Paint.Style.FILL
            }
        } else {
            oval(canvas, 14f, 17f, 50f, 48f, 0xff185c69.toInt())
            triangle(canvas, 15f, 30f, 23f, 14f, 30f, 27f, 0xff185c69.toInt())
            triangle(canvas, 49f, 30f, 41f, 14f, 34f, 27f, 0xff185c69.toInt())
            circle(canvas, 25f, 31f, 5f, Color.WHITE); circle(canvas, 39f, 31f, 5f, Color.WHITE)
            circle(canvas, 26f, 31f, 1.7f, INK); circle(canvas, 38f, 31f, 1.7f, INK)
            triangle(canvas, 28f, 35f, 36f, 35f, 32f, 41f, 0xffffc84f.toInt())
        }
        canvas.restore()
        val dot = when (moment) {
            AvatarMoment.APPROVAL -> 0xffb86c10.toInt()
            AvatarMoment.DISCONNECTED, AvatarMoment.MIC_UNAVAILABLE, AvatarMoment.ENDED -> 0xffa62d45.toInt()
            AvatarMoment.LISTENING, AvatarMoment.RESULT -> 0xff227446.toInt()
            AvatarMoment.IDLE -> 0xff646977.toInt()
            else -> 0xff255abd.toInt()
        }
        circle(canvas, 50f, 49f, 8.3f, Color.WHITE)
        circle(canvas, 50f, 49f, 6.3f, dot)
        if (moment == AvatarMoment.APPROVAL) {
            circle(canvas, 50f, 52f, .9f, Color.WHITE)
            oval(canvas, 49f, 45f, 51f, 50f, Color.WHITE)
        }
        canvas.restoreToCount(saved)
        if (moving && isShown && windowVisibility == VISIBLE) postInvalidateOnAnimation()
    }

    private fun circle(c: Canvas, x: Float, y: Float, radius: Float, color: Int) {
        paint.color = color
        c.drawCircle(x, y, radius, paint)
    }

    private fun oval(c: Canvas, l: Float, top: Float, r: Float, b: Float, color: Int) {
        paint.color = color
        box.set(l, top, r, b)
        c.drawOval(box, paint)
    }

    private fun triangle(c: Canvas, x: Float, y: Float, a: Float, b: Float, m: Float, n: Float, color: Int) {
        path.reset(); path.moveTo(x, y); path.lineTo(a, b); path.lineTo(m, n); path.close()
        paint.color = color
        c.drawPath(path, paint)
    }

    companion object {
        private const val INK = 0xff191529.toInt()
    }
}

internal fun accessibleAvatarLabel(avatar: VoiceAvatar, status: AvatarMoment) = "${avatar.label}، ${status.label}"

/** Presentation preferences only, deliberately separate from voice authorization and task records. */
internal object VoiceAvatarSettings {
    private const val FILE = "eagle_voice_companion"
    private val change = kotlinx.coroutines.flow.MutableStateFlow(0L)
    val revision: kotlinx.coroutines.flow.StateFlow<Long> get() = change
    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    fun voiceIndex(context: Context) = prefs(context).getInt("voice", 0).coerceIn(0, 3)
    fun voiceIndex(context: Context, index: Int) {
        if (index !in 0..3 || voiceIndex(context) == index) return
        prefs(context).edit().putInt("voice", index).apply()
        change.update { it + 1 }
    }
    fun choice(context: Context): AvatarChoice = AvatarChoice.entries.firstOrNull {
        it.name == prefs(context).getString("choice", null)
    } ?: AvatarChoice.AUTO

    fun choice(context: Context, choice: AvatarChoice) {
        prefs(context).edit().putString("choice", choice.name).apply()
        change.update { it + 1 }
    }

    fun selected(context: Context, state: LiveSessionState): VoiceAvatar =
        choice(context).avatar(if (state.active) state.voiceName else VoiceProfile.voice(voiceIndex(context)))

    fun moment(state: LiveSessionState, pending: Boolean, rows: List<LiveTaskRow>): AvatarMoment =
        AvatarMoment.from(state.active, state.connectionLost, state.phase, pending,
            rows.lastOrNull()?.state, rows.lastOrNull()?.displayResult != null,
            rows.any { it.state in setOf("QUEUED", "RUNNING", "CANCELLING") })
}

internal class VoiceAvatarHeader(private val owner: android.app.Activity, parent: android.widget.LinearLayout) {
    private val view = VoiceAvatarView(owner)
    private val title = android.widget.Button(owner).apply {
        isAllCaps = false
        setOnClickListener { choose() }
    }
    private data class Update(val state: LiveSessionState, val pending: Boolean, val rows: List<LiveTaskRow>)

    init {
        val size = (56f * owner.resources.displayMetrics.density).toInt()
        parent.addView(android.widget.LinearLayout(owner).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = android.view.Gravity.RIGHT or android.view.Gravity.CENTER_VERTICAL
            addView(title)
            addView(view, android.widget.LinearLayout.LayoutParams(size, size))
        })
        refresh(Update(LiveVoiceService.state.value, LiveVoiceService.approvals.pending.value != null, LiveVoiceService.taskRows.value))
    }

    private fun choose() {
        val choices = AvatarChoice.entries
        android.app.AlertDialog.Builder(owner).setTitle("شخصية إيجل")
            .setSingleChoiceItems(choices.map { it.label }.toTypedArray(), VoiceAvatarSettings.choice(owner).ordinal) { dialog, i ->
                VoiceAvatarSettings.choice(owner, choices[i]); dialog.dismiss()
            }.setNegativeButton("إغلاق", null).show()
    }

    fun bindVoicePicker(picker: android.widget.Spinner) {
        picker.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, child: View?, position: Int, id: Long) {
                if (!LiveVoiceService.state.value.active) VoiceAvatarSettings.voiceIndex(owner, position)
                refresh(Update(LiveVoiceService.state.value, LiveVoiceService.approvals.pending.value != null, LiveVoiceService.taskRows.value))
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }
    }

    suspend fun observe() = kotlinx.coroutines.flow.combine(
        LiveVoiceService.state, LiveVoiceService.approvals.pending, LiveVoiceService.taskRows, VoiceAvatarSettings.revision
    ) { state, pending, rows, _ -> Update(state, pending != null, rows) }.collect(::refresh)

    private fun refresh(update: Update) {
        title.text = "الشخصية: " + VoiceAvatarSettings.choice(owner).label
        view.render(VoiceAvatarSettings.selected(owner, update.state),
            VoiceAvatarSettings.moment(update.state, update.pending, update.rows))
    }
}
