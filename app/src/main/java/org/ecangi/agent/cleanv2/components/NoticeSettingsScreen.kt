package org.ecangi.agent.cleanv2.components

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.ecangi.agent.cleanv2.offMain
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.diag.Stamp
import org.ecangi.agent.iaaa.notice.DeliveryHealth
import org.ecangi.agent.iaaa.notice.NoticeGap
import org.ecangi.agent.iaaa.notice.NoticeKind
import org.ecangi.agent.iaaa.notice.NoticeLedger
import org.ecangi.agent.iaaa.notice.NoticeLevel
import org.ecangi.agent.iaaa.notice.NoticeSettings
import org.ecangi.agent.iaaa.notice.NoticeWords
import org.ecangi.agent.iaaa.progress.ProgressWords
import org.ecangi.agent.iaaa.progress.WorkPace

private const val RECENT = 15
private const val LOOK_MS = 2000L

/** Pure: the latest notices, newest first, each with what became of it. */
internal fun recentNotices(rows: List<NoticeLedger.Row>): List<String> =
    rows.sortedByDescending { it.at }.take(RECENT)
        .map { "${it.kind.label} · ${Stamp.full(it.at)}\n${NoticeWords.state(it)}" }

/** NTF-02: everything about notices in one place. */
@Composable
internal fun noticeEntry() {
    var open by remember { mutableStateOf(false) }
    NavigationDrawerItem(
        label = { Text(tr("الإشعارات والتذكيرات")) },
        icon = { Icon(Icons.Default.Notifications, contentDescription = null) },
        selected = false, modifier = Modifier.testTag("drawer-notices"), onClick = { open = true })
    if (open) noticeSettingsDialog { open = false }
}

@Composable
internal fun noticeSettingsDialog(onClose: () -> Unit) {
    AlertDialog(onDismissRequest = onClose, modifier = Modifier.testTag("eagle-notice-settings"),
        title = { Text(tr("الإشعارات والتذكيرات")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                heading(tr("هل تصل الإشعارات؟"))
                health()
                heading(tr("التذكيرات القادمة"))
                upcomingReminders()
                heading(tr("الخصوصية خارج إيجل"))
                privacyChoice()
                heading(tr("تنبيهات تحتاجك"))
                NoticeKind.entries.filter { it.level == NoticeLevel.ALERT }.forEach { kindRow(it) }
                heading(tr("للعلم فقط"))
                NoticeKind.entries.filter { it.level == NoticeLevel.INFO }.forEach { kindRow(it) }
                NoticeKind.entries.filter { it.level == NoticeLevel.PROGRESS }.forEach { kindRow(it) }
                workPace()
                heading(tr("آخر الإشعارات"))
                recent()
                heading(tr("ما لا يستطيع أي تطبيق ضمانه"))
                DeliveryHealth.always().forEach { Text("• $it", style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(tr("إغلاق")) } })
}

@Composable
private fun heading(text: String) =
    Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)

/** Looked at again while it is open: he may come back from the phone's settings with something changed. */
@Composable
private fun health() {
    val context = LocalContext.current
    var limits by remember { mutableStateOf<List<DeliveryHealth.Limit>?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            limits = offMain { DeliveryHealth.limits(DeliveryHealth.read(context)) }
            delay(LOOK_MS)
        }
    }
    if (limits?.isEmpty() == true)
        Text(tr("لا شيء في إعدادات هاتفك يمنعها الآن."), style = MaterialTheme.typography.bodyMedium)
    limits.orEmpty().forEach { limit ->
        Text(limit.text, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.announced())
        TextButton(onClick = { openPage(context, limit) }) { Text(tr("افتح الإعداد")) }
    }
}

/** A phone without that page gets the app's own page instead. */
private fun openPage(context: Context, limit: DeliveryHealth.Limit) {
    runCatching { context.startActivity(DeliveryHealth.page(context, limit)) }.onFailure {
        runCatching { context.startActivity(DeliveryHealth.page(context, limit.copy(fix = DeliveryHealth.Fix.APP))) }
    }
}

@Composable
private fun privacyChoice() {
    val context = LocalContext.current
    var privacy by remember { mutableStateOf(NoticeSettings.privacy(context)) }
    TextButton(onClick = { privacy = NoticeSettings.next(privacy); NoticeSettings.set(context, privacy) },
        modifier = Modifier.testTag("eagle-notice-privacy")) { Text(NoticeWords.privacy(privacy)) }
}

@Composable
private fun kindRow(kind: NoticeKind) {
    val context = LocalContext.current
    var sound by remember(kind) { mutableStateOf(NoticeSettings.sound(context, kind)) }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(kind.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { sound = NoticeSettings.next(kind, sound); NoticeSettings.set(context, kind, sound) },
            modifier = Modifier.testTag("eagle-notice-" + kind.name)
                .named(noticeSoundLabel(kind.label, NoticeWords.sound(sound)))) { Text(NoticeWords.sound(sound)) }
    }
}

/** How often he hears where long work has got to; one tap is the next choice. */
@Composable
private fun workPace() {
    val context = LocalContext.current
    var minutes by remember { mutableStateOf(WorkPace.minutes(context)) }
    TextButton(onClick = { minutes = WorkPace.next(minutes); WorkPace.set(context, minutes) },
        modifier = Modifier.testTag("eagle-work-pace")) {
            Text(tr("رسالة عن العمل الطويل كل %s", ProgressWords.minutes(minutes * ProgressWords.MINUTE))) }
}

@Composable
private fun recent() {
    val app = LocalContext.current.applicationContext
    var lines by remember { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(Unit) {
        lines = offMain {
            runCatching { recentNotices(NoticeLedger.of(app).all()) }.getOrElse { listOf(tr("تعذّر فتح السجل الآن")) }
        }
    }
    NoticeWords.gap(NoticeGap.since(app))?.let {
        Text(it, Modifier.announced(), MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
    }
    if (lines?.isEmpty() == true) Text(tr("لا إشعارات بعد."), style = MaterialTheme.typography.bodyMedium)
    lines.orEmpty().forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
}

/** Multiple notice types may share the same sound setting. The focus label must identify which type is changed. */
internal fun noticeSoundLabel(kind: String, sound: String) = "$kind · $sound"
