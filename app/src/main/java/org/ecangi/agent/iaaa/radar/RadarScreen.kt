package org.ecangi.agent.iaaa.radar

import org.ecangi.agent.cleanv2.components.ApprovalWords
import org.ecangi.agent.cleanv2.components.announced
import org.ecangi.agent.cleanv2.components.WhyNot
import org.ecangi.agent.cleanv2.components.named
import org.ecangi.agent.cleanv2.components.why
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.ModelProviderFactory
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.ecangi.agent.cleanv2.UiWords
import java.time.Instant
import org.ecangi.agent.cleanv2.offMain
import org.ecangi.agent.cleanv2.rememberMainScope

/** Arabic and French are written beside each call; English comes from the shared dictionary. */
internal fun radarText(ar: Boolean, arabic: String, french: String): String =
    if (ar) arabic else if (java.util.Locale.getDefault().language == "fr") french else UiWords.translate(arabic, "en")

@Composable
internal fun radarScreen(onClose: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val arabic = LocalConfiguration.current.locales[0].language == "ar"
    val runtime = remember(context) { RadarRuntime.get(context) }
    val scope = rememberMainScope()
    var state by remember { mutableStateOf<RadarState?>(null) }
    var profile by remember { mutableStateOf<ConfirmedProfile?>(null) }
    var busy by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    var draftFor by remember { mutableStateOf<OpportunityRecord?>(null) }
    var gmail by remember { mutableStateOf(false) }
    val error = radarText(arabic, "تعذّر إتمام العملية؛ لم تثبت النتيجة.", "Opération non confirmée.")
    fun run(operation: suspend () -> RadarState?) {
        if (busy) return
        busy = true
        feedback = ""
        scope.launch {
            try {
                val result = offMain { operation() }
                if (result != null) { state = result; feedback = "" } else feedback = error
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                feedback = error
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(runtime) { run({ runtime.snapshot() }) }
    LaunchedEffect(state?.scanSerial) { profile = offMain { RadarProfile.read(context) } }
    if (gmail) {
        radarGmailScreen(arabic, onImported = { gmail = false; run({ runtime.snapshot() }) }, close = { gmail = false })
        return
    }
    AlertDialog(onDismissRequest = onClose,
        title = { Text(radarText(arabic, "رادار الفرص", "Radar des opportunités")) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 540.dp).verticalScroll(rememberScrollState())) {
                if (state != null) {
                    val providerId = remember(state) { ModelProviderFactory.primaryId(context) }
                    radarSettings(state!!.config, busy, arabic, profile, providerId) { config ->
                        run({ runtime.configure(config) })
                    }
                    TextButton(enabled = !busy && state?.config?.approved == true, modifier = Modifier.why(WhyNot.first(busy to WhyNot.WORKING, (state?.config?.approved != true) to tr("وافق على الإعدادات أولاً."))), onClick = {
                        run({ runtime.scan(null, recurring = false) })
                    }) { Text(radarText(arabic, "مسح المصدر الآن", "Analyser la source")) }
                    TextButton(enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), onClick = { run({ runtime.stop(); runtime.snapshot() }) }) {
                        Text(radarText(arabic, "إيقاف الرصد", "Arrêter la surveillance"))
                    }
                    TextButton(enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), onClick = { gmail = true }) {
                        Text(radarText(arabic, "قراءة تنبيهات Gmail", "Lire les alertes Gmail"))
                    }
                    radarManualImport(arabic, busy) { record ->
                        val generation = state!!.generation
                        run({ runtime.importLead(generation, record) })
                    }
                    Text(radarScanLabel(state!!, arabic))
                    radarSourceLabels(state!!, arabic)
                    RadarRanker.rank(state!!, profile, Instant.now(), providerId).forEach { ranked ->
                        val record = ranked.record
                        HorizontalDivider()
                        val assessment = RadarSemanticMatcher.current(record, state!!.config, profile, providerId)
                        radarRecordRow(ranked, profile, assessment, arabic, busy, onDecide = { decision ->
                            run({ runtime.decide(record.notice, decision) })
                        }, onDraft = { draftFor = record })
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (feedback.isNotBlank()) Text(feedback, color = MaterialTheme.colorScheme.error, modifier = Modifier.announced())
                TextButton(enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), onClick = { run({ runtime.snapshot() }) }) {
                    Text(radarText(arabic, "تحديث الحالة", "Actualiser"))
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(radarText(arabic, "إغلاق", "Fermer")) } })
    draftFor?.let { record -> radarDraftDialog(record, arabic) { draftFor = null } }

}

/** A moment as he reads every other one in Eagle, on his own clock. */
internal fun radarMoment(at: Instant): String = org.ecangi.agent.iaaa.diag.Stamp.full(at.toEpochMilli())

@Composable
private fun radarSourceLabels(state: RadarState, ar: Boolean) {
    RadarSources.policies(state.config?.approved == true).forEach { source ->
        val status = if (source.permission != SourcePermission.VERIFIED)
            radarText(ar, " — غير متاح للرصد الآلي", " — surveillance automatique indisponible")
        else radarText(ar, " — مأذون بالإعدادات", " — autorisé dans les paramètres")
        Text(source.publisher + status, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun radarCheck(label: String, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row { Checkbox(checked = checked, onCheckedChange = change, enabled = enabled, modifier = Modifier.named(label).why(WhyNot.working(!enabled))); Text(label) }
}

internal fun radarScanLabel(state: RadarState, ar: Boolean): String {
    val status = when (state.lastScanState) {
        null -> radarText(ar, "لم يحدث مسح بعد", "Aucune analyse")
        ScanState.COMPLETE -> radarText(ar, "اكتمل مسح المصدر المسجّل", "Source enregistrée analysée")
        ScanState.DEGRADED -> radarText(ar, "مسح ناقص أو مصدر غير متاح", "Analyse partielle ou source indisponible")
        ScanState.BUDGET_EXHAUSTED -> radarText(ar, "بلغ حد المسح", "Limite d’analyse atteinte")
        ScanState.STOPPED -> radarText(ar, "توقّف المسح", "Analyse arrêtée")
    }
    val more = if (state.sourcesWithMore.isEmpty()) "" else
        radarText(ar, " · نتائج لم تُقرأ", " · Résultats non lus")
    val failed = if (state.unavailable.isEmpty()) "" else
        radarText(ar, " · تعذّر الوصول إلى مصدر أو التحقق من بعض السجلات",
            " · Source inaccessible ou notices non vérifiables")
    return status + more + failed + (state.lastScanAt?.let { "\n" + radarMoment(it) } ?: "") + "\n" + deliveryLabel(state, ar)
}

@Composable
private fun radarRecordRow(ranked: RankedOpportunity, profile: ConfirmedProfile?,
                           assessment: RadarProfessionalAssessment?, ar: Boolean, busy: Boolean,
                           onDecide: (OwnerDecision) -> Unit, onDraft: () -> Unit) {
    val record = ranked.record
    val n = record.notice
    Text(n.title, style = MaterialTheme.typography.titleMedium)
    n.organization?.let { Text(it) }
    val kind = when (n.category) {
        NoticeCategory.VERIFIED_VACANCY -> radarText(ar, "وظيفة", "Emploi")
        NoticeCategory.CONSULTANCY -> radarText(ar, "استشارة", "Consultance")
        else -> radarText(ar, "إشارة تحتاج التحقق", "Piste à vérifier")
    }
    val verified = if (record.verification == Verification.CONFIRMED) {
        radarText(ar, "موثّقة عند آخر قراءة", "Documentée lors de la dernière lecture")
    } else radarText(ar, "غير مؤكدة", "Non confirmée")
    Text("$kind · $verified")
    n.location?.let { Text(it) }
    Text((radarText(ar, "الموعد: ", "Échéance : ")) + (n.deadline?.let { runCatching { radarMoment(Instant.parse(it.toString())) }.getOrNull() ?: ApprovalWords.moment(it.toString()) ?: it.toString() } ?: radarText(ar, "غير معلوم",
        "Inconnue")))
    Text((radarText(ar, "التعويض: ", "Rémunération : ")) + (n.compensation ?: radarText(ar, "غير معلن", "Non publiée")))
    record.lastVerified?.let { Text((radarText(ar, "آخر تحقق: ", "Dernière vérification : ")) + radarMoment(it)) }
    val opening = when (record.opening(Instant.now())) {
        Opening.OPEN -> radarText(ar, "الموعد لم ينقضِ عند آخر تحقق", "Échéance non dépassée lors de la vérification")
        Opening.EXPIRED -> radarText(ar, "منتهية", "Expirée")
        else -> radarText(ar, "الوضع الحالي غير مؤكد", "Statut actuel non confirmé")
    }
    Text(opening)
    radarMatchSummary(ranked.match, ar)
    if (MatchCriterion.FUNCTION in ranked.match.explanations) {
        Text(radarText(ar, "ملاءمة وظيفية مؤقتة، وليست إثباتاً للأهلية أو المهارات.",
            "Adéquation de fonction provisoire, pas une preuve de compétences ou d’admissibilité."))
        assessment?.factId?.let { id ->
            profile?.facts?.singleOrNull { it.id == id }?.value?.let { Text(it) }
        }
    }
    SelectionContainer { Text(record.evidence.firstOrNull()?.url.orEmpty()) }
    radarRecordActions(record, ar, busy, onDecide, onDraft)
}

@Composable
private fun radarMatchSummary(match: MatchRange, ar: Boolean) {
    Text((radarText(ar, "نطاق التوافق المؤقت: ", "Adéquation provisoire : ")) +
        "${match.minimum}–${match.maximum}/100")
    Text(radarText(ar, "الأهلية غير مؤكدة؛ ليس احتمال نجاح",
        "Admissibilité non confirmée ; pas une probabilité de succès"))
    if (MatchCriterion.GEOGRAPHY in match.explanations) Text(radarText(ar, "الدولة توافق اختيارك",
        "Pays conforme à votre choix"))
    if (match.unknownCriteria.isNotEmpty()) Text((radarText(ar, "عوامل تحتاج أدلة: ", "Critères à documenter : ")) +
        match.unknownCriteria.joinToString { criterionLabel(it, ar) })
}

@Composable
private fun radarRecordActions(record: OpportunityRecord, ar: Boolean, busy: Boolean,
                               onDecide: (OwnerDecision) -> Unit, onDraft: () -> Unit) {
    val current = when (record.decision) {
        OwnerDecision.NONE -> radarText(ar, "قيد المراجعة", "À examiner")
        OwnerDecision.SAVED -> radarText(ar, "محفوظة", "Enregistrée")
        OwnerDecision.REJECTED -> radarText(ar, "مرفوضة", "Écartée")
        OwnerDecision.APPLIED -> radarText(ar, "أبلغت بالتقديم", "Candidature déclarée")
    }
    Text(current)
    TextButton(enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), onClick = { onDecide(OwnerDecision.SAVED) }) { Text(radarText(ar, "حفظ", "Garder")) }
    TextButton(enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), onClick = { onDecide(OwnerDecision.REJECTED) }) { Text(radarText(ar, "رفض",
        "Écarter")) }
    TextButton(enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), onClick = { onDecide(OwnerDecision.APPLIED) }) {
        Text(radarText(ar, "أبلغ بأنني تقدّمت", "Déclarer ma candidature"))
    }
    TextButton(enabled = !busy && record.verification == Verification.CONFIRMED, modifier = Modifier.why(WhyNot.first(busy to WhyNot.WORKING, (record.verification != Verification.CONFIRMED) to tr("لم يتأكد Eagle من هذه الفرصة بعد."))), onClick = onDraft) {
        Text(radarText(ar, "مسودة محلية فقط", "Brouillon local uniquement"))
    }
}
