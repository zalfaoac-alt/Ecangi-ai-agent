package org.ecangi.agent.iaaa.radar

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
internal fun radarSettings(config: RadarConfig?, busy: Boolean, ar: Boolean, save: (RadarConfig) -> Unit) {
    var country by remember(config) { mutableStateOf(config?.country.orEmpty()) }
    var appName by remember(config) { mutableStateOf(config?.appName.orEmpty()) }
    var approved by remember(config) { mutableStateOf(config?.approved == true) }
    var recurring by remember(config) { mutableStateOf(config?.recurring == true) }
    var notifications by remember(config) { mutableStateOf(config?.notifications == true) }
    Text(radarText(ar, "المصدر: ReliefWeb. تُرسل الدولة المختارة والمعرّف المعتمد فقط.",
        "Source : ReliefWeb. Seuls le pays choisi et l’identifiant approuvé sont transmis."))
    OutlinedTextField(country, { country = it }, enabled = !busy, singleLine = true,
        label = { Text(radarText(ar, "الدولة", "Pays")) })
    OutlinedTextField(appName, { appName = it; approved = false }, enabled = !busy, singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        label = { Text(radarText(ar, "معرّف التطبيق المعتمد", "Identifiant d’application approuvé")) })
    radarCheck(radarText(ar, "أؤكد اعتماد هذا المعرّف من المصدر", "Je confirme l’approbation par la source"),
        approved, !busy) { approved = it }
    radarCheck(radarText(ar, "رصد يومي عند توافر الشبكة", "Surveillance quotidienne selon le réseau"),
        recurring, !busy) { recurring = it }
    radarCheck(radarText(ar, "إشعار محلي اختياري", "Notification locale facultative"),
        notifications, !busy) { notifications = it }
    var editWeights by remember { mutableStateOf(false) }
    var weights by remember(config) { mutableStateOf(config?.weights ?: MatchWeights()) }
    TextButton(enabled = !busy, onClick = { editWeights = true }) {
        Text(radarText(ar, "أوزان التوافق", "Poids d’adéquation"))
    }
    if (editWeights) radarWeightsDialog(weights, ar, { weights = it; editWeights = false }) { editWeights = false }
    val next = RadarConfig(country, appName, recurring && approved, notifications && approved, approved, weights)
    TextButton(enabled = !busy && (!approved || ReliefWebAdapter.request(next) != null),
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
        }, confirmButton = { TextButton(enabled = result != null, onClick = { result?.let(save) }) {
            Text(radarText(ar, "حفظ", "Enregistrer"))
        } }, dismissButton = { TextButton(onClick = close) { Text(radarText(ar, "إلغاء", "Annuler")) } })
}

internal fun validRadarWeights(values: Map<MatchCriterion, String>): MatchWeights? =
    runCatching { MatchWeights(values.mapValues { it.value.toInt() }) }.getOrNull()
