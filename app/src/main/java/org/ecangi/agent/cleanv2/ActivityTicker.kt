package org.ecangi.agent.cleanv2

import android.content.Context
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.ecangi.agent.iaaa.execution.ActivityFeed
import org.ecangi.agent.voice.live.LiveVoiceService

/** Pure: the text shown on the scrolling line. Empty feed gives a calm default. */
internal fun tickerText(lines: List<String>): String =
    if (lines.isEmpty()) "Eagle جاهز" else lines.joinToString("   •   ")

private const val UI_PREFS = "eagle_ui"
private const val KEY_TICKER = "ticker_enabled"

/** The on/off switch for the ticker, kept per device. Default: on. */
internal fun tickerEnabled(context: Context): Boolean =
    context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE).getBoolean(KEY_TICKER, true)

internal fun setTickerEnabled(context: Context, on: Boolean) {
    context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_TICKER, on).apply()
}

/** A thin strip under the top bar: a scrolling line of what Eagle is doing, a switch, tap for details. */
@Composable
fun ActivityTicker() {
    val context = LocalContext.current.applicationContext
    val lines by ActivityFeed.lines.collectAsState()
    val pending by LiveVoiceService.approvals.pending.collectAsState()
    var on by remember { mutableStateOf(tickerEnabled(context)) }
    var details by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            if (on || pending != null) {
                Text(
                    text = if (pending != null) "بانتظار موافقتك: ${pending?.title.orEmpty()}" else tickerText(lines),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    modifier = Modifier.weight(1f).basicMarquee().clickable { details = true }.padding(vertical = 4.dp)
                )
            } else {
                Text("الشريط مُطفأ", style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f).padding(vertical = 4.dp))
            }
            Switch(checked = on, onCheckedChange = { on = it; setTickerEnabled(context, it) })
        }
    }

    if (details) {
        AlertDialog(
            onDismissRequest = { details = false },
            confirmButton = { TextButton(onClick = { details = false }) { Text("إغلاق") } },
            title = { Text("ماذا يفعل Eagle") },
            text = {
                if (lines.isEmpty()) Text("لا يوجد نشاط بعد.")
                else LazyColumn(Modifier.size(width = 280.dp, height = 320.dp)) {
                    items(lines.asReversed()) { line -> Text(line, Modifier.padding(vertical = 4.dp)) }
                }
            }
        )
    }
}

/**
 * Small animated avatar in the top-end corner. It only mirrors state:
 * grey = idle, blue pulse = listening, amber = waiting for your approval, green rotating = working.
 * The name ("ليو" or "ميشكا") is a setting chosen by the owner, never assumed.
 */
@Composable
fun ChatAvatar(modifier: Modifier = Modifier) {
    val state by LiveVoiceService.state.collectAsState()
    val pending by LiveVoiceService.approvals.pending.collectAsState()
    val transition = rememberInfiniteTransition(label = "avatar")
    val phase by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart), label = "phase"
    )
    val mood = avatarMood(active = state.active, waiting = pending != null)
    Canvas(modifier.size(36.dp)) {
        val r = size.minDimension / 2
        val pulse = if (mood == AvatarMood.LISTENING) 1f + 0.12f * kotlin.math.sin(phase * 6.28f) else 1f
        drawCircle(color = mood.color(), radius = r * 0.9f * pulse, center = Offset(r, r))
        if (mood == AvatarMood.WORKING) {
            val angle = phase * 360f
            drawArc(color = Color.White, startAngle = angle, sweepAngle = 90f, useCenter = false,
                topLeft = Offset(r * 0.2f, r * 0.2f), size = Size(r * 1.6f, r * 1.6f))
        }
    }
}

internal enum class AvatarMood { IDLE, LISTENING, WAITING, WORKING }

/** Pure: the avatar state from the two facts the app already has. */
internal fun avatarMood(active: Boolean, waiting: Boolean): AvatarMood = when {
    waiting -> AvatarMood.WAITING
    active -> AvatarMood.LISTENING
    else -> AvatarMood.IDLE
}

private fun AvatarMood.color(): Color = when (this) {
    AvatarMood.IDLE -> Color.Gray
    AvatarMood.LISTENING -> Color(0xFF1E88E5)
    AvatarMood.WAITING -> Color(0xFFFFA000)
    AvatarMood.WORKING -> Color(0xFF43A047)
}
