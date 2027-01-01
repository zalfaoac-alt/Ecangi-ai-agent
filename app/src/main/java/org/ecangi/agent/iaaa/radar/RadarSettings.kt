package org.ecangi.agent.iaaa.radar

import org.ecangi.agent.cleanv2.components.WhyNot
import org.ecangi.agent.cleanv2.components.why
import org.ecangi.agent.cleanv2.tr
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

@Composable
internal fun radarSettings(config: RadarConfig?, busy: Boolean, ar: Boolean, profile: ConfirmedProfile?,
                           providerId: String, save: (RadarConfig) -> Unit) {
    var country by remember(config) { mutableStateOf(config?.country.orEmpty()) }
    var appName by remember(config) { mutableStateOf(config?.appName.orEmpty()) }
    var approved by remember(config) { mutableStateOf(config?.approved == true) }
    var recurring by remember(config) { mutableStateOf(config?.recurring == true) }
    var notifications by remember(config) { mutableStateOf(config?.notifications == true) }
    Text(radarText(ar, "المصدر: ReliefWeb. تُرسل الدولة المختارة والمعرّف المعتمد فقط.",
        "Source : ReliefWeb. Seuls le pays choisi et l’identifiant approuvé sont transmis."))
    OutlinedTextField(country, { country = it }, enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), singleLine = true,
        label = { Text(radarText(ar, "الدولة", "Pays")) })
    OutlinedTextField(appName, { appName = it; approved = false }, enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        label = { Text(radarText(ar, "معرّف التطبيق المعتمد", "Identifiant d’application approuvé")) })
    radarCheck(radarText(ar, "أؤكد اعتماد هذا المعرّف من المصدر", "Je confirme l’approbation par la source"),
        approved, !busy) { approved = it }
    radarCheck(radarText(ar, "رصد يومي عند توافر الشبكة", "Surveillance quotidienne selon le réseau"),
        recurring, !busy) { recurring = it }
    radarCheck(radarText(ar, "إشعار محلي اختياري", "Notification locale facultative"),
        notifications, !busy) { notifications = it }
    var semanticConsent by remember(config, profile?.revision, providerId) {
        mutableStateOf(config?.semanticConsent?.takeIf {
            it.providerId == providerId && it.profileRevision == profile?.revision
        })
    }
    var editConsent by remember { mutableStateOf(false) }
    TextButton(enabled = !busy && approved && profile != null, modifier = Modifier.why(WhyNot.first(busy to WhyNot.WORKING, !approved to tr("وافق على الإعدادات أولاً."), (profile == null) to WhyNot.LOADING)), onClick = { editConsent = true }) {
        Text(radarText(ar, "إذن تقييم الملاءمة المهنية", "Autorisation d’adéquation professionnelle"))
    }
    if (semanticConsent != null) {
        Text(radarText(ar, "المزوّد المأذون: ", "Fournisseur autorisé : ") + providerId)
        TextButton(enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), onClick = { semanticConsent = null }) {
            Text(radarText(ar, "إلغاء إذن التقييم", "Révoquer l’autorisation"))
        }
    }
    if (editConsent && profile != null) radarSemanticConsentDialog(profile, providerId, semanticConsent, ar,
        { semanticConsent = it; editConsent = false }, { editConsent = false })
    var editWeights by remember { mutableStateOf(false) }
    var weights by remember(config) { mutableStateOf(config?.weights ?: MatchWeights()) }
    TextButton(enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), onClick = { editWeights = true }) {
        Text(radarText(ar, "أوزان التوافق", "Poids d’adéquation"))
    }
    if (editWeights) radarWeightsDialog(weights, ar, { weights = it; editWeights = false }) { editWeights = false }
    val next = RadarConfig(country, appName, recurring && approved, notifications && approved, approved, weights,
        semanticConsent.takeIf { approved })
    TextButton(enabled = !busy && (!approved || ReliefWebAdapter.request(next) != null), modifier = Modifier.why(WhyNot.first(busy to WhyNot.WORKING, (approved && ReliefWebAdapter.request(next) == null) to tr("أكمل الإعدادات أعلاه أولاً."))),
        onClick = { save(next) }) { Text(radarText(ar, "حفظ الإعدادات", "Enregistrer")) }
}

internal fun criterionLabel(criterion: MatchCriterion, ar: Boolean): String = when (criterion) {
    MatchCriterion.SKILLS -> radarText(ar, "المهارات", "Compétences")
    MatchCriterion.FUNCTION -> radarText(ar, "الوظيفة", "Fonction")
    MatchCriterion.ELIGIBILITY -> radarText(ar, "الأهلية", "Admissibilité")
    MatchCriterion.GOAL -> radarText(ar, "الهدف", "Objectif")
    MatchCriterion.STABILITY -> radarText(ar, "الاستقرار", "Stabilité")
    MatchCriterion.GEOGRAPHY -> radarText(ar, "الموقع", "Lieu")
}

@Composable
private fun radarWeightsDialog(weights: MatchWeights, ar: Boolean, save: (MatchWeights) -> Unit, close: () -> Unit) {
    var values by remember { mutableStateOf(weights.values.mapValues { it.value.toString() }) }
    val result = validRadarWeights(values)
    AlertDialog(onDismissRequest = close, title = { Text(radarText(ar, "مجموع الأوزان 100", "Total des poids : 100")) },
        text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                MatchCriterion.entries.forEach { criterion ->
                    OutlinedTextField(values.getValue(criterion), { values = values + (criterion to it) },
                        singleLine = true, label = { Text(criterionLabel(criterion, ar)) })
                }
            }
        }, confirmButton = { TextButton(enabled = result != null, modifier = Modifier.why(WhyNot.first((result == null) to tr("املأ الخانات أولاً."))), onClick = { result?.let(save) }) {
            Text(radarText(ar, "حفظ", "Enregistrer"))
        } }, dismissButton = { TextButton(onClick = close) { Text(radarText(ar, "إلغاء", "Annuler")) } })
}

internal fun validRadarWeights(values: Map<MatchCriterion, String>): MatchWeights? =
    runCatching { MatchWeights(values.mapValues { it.value.toInt() }) }.getOrNull()

@Composable
private fun radarSemanticConsentDialog(profile: ConfirmedProfile, providerId: String,
                                       consent: RadarSemanticConsent?, ar: Boolean,
                                       save: (RadarSemanticConsent) -> Unit, close: () -> Unit) {
    val eligible = remember(profile.revision) { RadarSemanticMatcher.selectableFacts(profile) }
    var chosen by remember(profile.revision, consent) { mutableStateOf(consent?.factIds.orEmpty()) }
    var scheduled by remember(profile.revision, consent) { mutableStateOf(consent?.recurring == true) }
    AlertDialog(onDismissRequest = close,
        title = { Text(radarText(ar, "الموافقة على مشاركة حقائق مهنية محددة", "Autoriser des faits professionnels sélectionnés")) },
        text = {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
                Text(radarText(ar,
                    "يُرسل إلى المزوّد المحدد أدناه نص الحقائق التي تختارها فقط وعناوين الفرص العامة. طلب واحد كحد أقصى لكل مسح، وقد يكون مدفوعاً. لا إرسال إلى مزوّد احتياطي؛ يتوقف الإذن عند تغيير المزوّد أو الملف.",
                    "Seuls les faits cochés et les titres publics sont transmis au fournisseur ci-dessous. Une requête par analyse au maximum, éventuellement payante. Aucun fournisseur de secours ; l’autorisation expire si le fournisseur ou le profil change."))
                Text(providerId)
                Text(radarText(ar, "اختر حتى ثماني حقائق تثبت خبرتك المهنية.", "Choisissez jusqu’à huit faits attestant votre expérience professionnelle."))
                eligible.forEach { fact ->
                    radarCheck(fact.value, fact.id in chosen, fact.id in chosen ||
                        chosen.size < RadarSemanticMatcher.MAX_FACTS) {
                        chosen = if (it) chosen + fact.id else chosen - fact.id
                    }
                }
                if (eligible.isEmpty()) Text(radarText(ar, "لا توجد حقائق مناسبة للمشاركة.", "Aucun fait sélectionnable."))
                radarCheck(radarText(ar, "أسمح بالتقييم أيضاً في المسح المجدول ضمن ميزانية المزوّد القائمة",
                    "J’autorise aussi les analyses planifiées dans le budget existant du fournisseur"),
                    scheduled, true) { scheduled = it }
            }
        },
        confirmButton = {
            TextButton(enabled = chosen.isNotEmpty() && chosen.size <= RadarSemanticMatcher.MAX_FACTS &&
                chosen.all { id -> eligible.any { it.id == id } }, modifier = Modifier.why(WhyNot.first(chosen.isEmpty() to tr("اختر شيئاً واحداً على الأقل."), (chosen.size > RadarSemanticMatcher.MAX_FACTS || chosen.any { id -> eligible.none { it.id == id } }) to tr("خفّف الاختيار أولاً."))), onClick = {
                save(RadarSemanticConsent(providerId, profile.revision, chosen, scheduled))
            }) { Text(radarText(ar, "أوافق على المزوّد والحقائق", "Autoriser le fournisseur et les faits")) }
        }, dismissButton = { TextButton(onClick = close) { Text(radarText(ar, "إلغاء", "Annuler")) } })
}
