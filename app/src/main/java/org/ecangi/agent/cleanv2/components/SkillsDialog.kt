package org.ecangi.agent.cleanv2.components

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.ecangi.agent.cleanv2.offMain
import org.ecangi.agent.cleanv2.rememberMainScope
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.skills.Skill
import org.ecangi.agent.iaaa.skills.SkillStore

/** Where a way of working stands, in words. */
internal fun skillState(s: Skill): String = when (s.state) {
    Skill.State.TRIAL -> tr("قيد التجربة")
    Skill.State.PROVEN -> tr("مثبتة")
    Skill.State.ASIDE -> tr("وُضعت جانباً لأنها فشلت")
} + " · " + tr("نجحت %s · فشلت %s", s.worked, s.failed)

/** Every way of working Eagle learned, to read and delete. */
@Composable
internal fun skillsDialog(context: Context, onDismiss: () -> Unit) {
    val scope = rememberMainScope()
    val store = remember(context) { SkillStore.of(context) }
    var all by remember { mutableStateOf<List<Skill>?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<Skill?>(null) }
    suspend fun reload() {
        try { all = offMain { store.all() }.sortedByDescending { it.used } } catch (e: CancellationException) { throw e }
        catch (_: Exception) { notice = tr("تعذّرت قراءة المهارات. أغلق هذه الشاشة وافتحها من جديد.") }
    }
    LaunchedEffect(store) { reload() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("مهارات تعلّمها Eagle")) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                notice?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.announced()) }
                when {
                    all == null && notice == null -> Text(tr("جارٍ التحميل…"))
                    all.isNullOrEmpty() -> Text(tr("لا مهارة بعد. عندما ينجز Eagle عملاً من عدة خطوات ويثبت أنه اكتمل، يكتب هنا كيف أنجزه ليعيده أسرع."))
                    else -> all.orEmpty().forEach { s ->
                        Text(s.title, style = MaterialTheme.typography.titleSmall)
                        Text(s.whenToUse)
                        s.steps.forEachIndexed { i, step -> Text("${i + 1}. $step", style = MaterialTheme.typography.bodySmall) }
                        s.avoid.forEach { Text(tr("تجنّب: %s", it), style = MaterialTheme.typography.bodySmall) }
                        Text(skillState(s), style = MaterialTheme.typography.labelSmall)
                        TextButton(onClick = { deleting = s }, modifier = Modifier.testTag("skill-delete-${s.id}")) { Text(tr("حذف")) }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("إغلاق")) } }
    )
    deleting?.let { s ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text(tr("حذف المهارة")) },
            text = { Text(s.title + "\n\n" + tr("لا يمكن التراجع عن ذلك.")) },
            confirmButton = { TextButton(onClick = { deleting = null; scope.launch {
                try { notice = if (offMain { store.delete(s.id) }) null else tr("لم يُحفظ التغيير") } catch (e: CancellationException) { throw e }
                catch (_: Exception) { notice = tr("لم يُحفظ التغيير") }
                reload()
            } }) { Text(tr("حذف")) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(tr("إلغاء")) } })
    }
}
