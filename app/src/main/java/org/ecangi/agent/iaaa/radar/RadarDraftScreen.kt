package org.ecangi.agent.iaaa.radar

import org.ecangi.agent.cleanv2.components.WhyNot
import org.ecangi.agent.cleanv2.components.why
import org.ecangi.agent.cleanv2.tr
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant

@Composable
internal fun radarDraftDialog(record: OpportunityRecord, ar: Boolean, close: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var profile by remember { mutableStateOf<ConfirmedProfile?>(null) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var output by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(record) {
        profile = withContext(Dispatchers.IO) { RadarProfile.read(context) }
        loading = false
    }
    AlertDialog(onDismissRequest = close, title = { Text(radarText(ar, "اختيار الحقائق للمسودة",
        "Faits pour le brouillon")) },
        text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                val facts = profile?.facts.orEmpty()
                if (!loading && facts.isEmpty()) Text(radarText(ar, "لا توجد حقائق شخصية مؤكدة ومتاحة",
                    "Aucun fait de profil vérifié disponible"))
                facts.forEach { fact ->
                    radarCheck(fact.value, fact.id in selected, !loading) {
                        selected = if (it) selected + fact.id else selected - fact.id
                        output = ""
                    }
                }
                SelectionContainer { Text(output) }
            }
        },
        confirmButton = {
            TextButton(enabled = !loading && profile != null && selected.isNotEmpty(), modifier = Modifier.why(WhyNot.first((loading || profile == null) to WhyNot.LOADING, selected.isEmpty() to tr("اختر شيئاً واحداً على الأقل."))), onClick = {
                val original = profile ?: return@TextButton
                val chosen = selected.toList()
                loading = true
                scope.launch {
                    try {
                        val result = withContext(Dispatchers.IO) {
                            val fresh = RadarProfile.read(context)
                            val snapshot = RadarRuntime.get(context).snapshot()
                            val current = RadarRanker.rank(snapshot, fresh,
                                Instant.now()).map { it.record }.singleOrNull {
                                OpportunityDeduper.sameIdentity(it.notice, record.notice)
                            }
                            buildRadarDraft(current, fresh, DraftFacts(original.revision, original, chosen), ar,
                                Instant.now())
                        }
                        output = (result as? DraftResult.Ready)?.body ?: radarText(ar, "تعذّر التحقق من المسودة",
                            "Brouillon non confirmé")
                    } finally { loading = false }
                }
            }) { Text(radarText(ar, "إنشاء مسودة", "Créer un brouillon")) }
        }, dismissButton = { TextButton(onClick = close) { Text(radarText(ar, "إغلاق", "Fermer")) } })
}

internal fun buildRadarDraft(record: OpportunityRecord?, fresh: ConfirmedProfile?, selection: DraftFacts,
    ar: Boolean, now: Instant): DraftResult? {
    if (fresh == null || record == null) return null
    return ApplicationDraftBuilder.build(record, selection.copy(currentRevision = fresh.revision),
        if (ar) DraftLanguage.ARABIC else DraftLanguage.FRENCH, now)
}
