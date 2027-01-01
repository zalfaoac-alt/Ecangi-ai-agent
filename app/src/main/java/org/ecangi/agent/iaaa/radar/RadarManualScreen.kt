package org.ecangi.agent.iaaa.radar

import org.ecangi.agent.cleanv2.components.WhyNot
import org.ecangi.agent.cleanv2.components.why
import org.ecangi.agent.cleanv2.tr
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import java.time.Instant

@Composable
internal fun radarManualScreen(ar: Boolean, save: (OpportunityRecord) -> Unit, close: () -> Unit) {
    var title by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    val lead = manualPreview(title, url, Instant.now())
    AlertDialog(onDismissRequest = close,
        title = { Text(radarText(ar, "إضافة إشارة للمراجعة", "Ajouter une piste à vérifier")) },
        text = {
            Column {
                Text(radarText(ar, "الإشارة غير مؤكدة ولا يُفتح الرابط تلقائياً.",
                    "Piste non confirmée ; le lien ne sera pas ouvert automatiquement."))
                OutlinedTextField(title, { title = it }, label = { Text(radarText(ar, "العنوان", "Titre")) })
                OutlinedTextField(url, { url = it }, label = { Text(radarText(ar, "الرابط الرسمي", "Lien officiel")) })
            }
        }, confirmButton = {
            TextButton(enabled = lead != null, modifier = Modifier.why(WhyNot.first((lead == null) to tr("املأ الخانات أولاً."))), onClick = { lead?.let(save) }) {
                Text(radarText(ar, "حفظ محلي", "Enregistrer localement"))
            }
        }, dismissButton = { TextButton(onClick = close) { Text(radarText(ar, "إلغاء", "Annuler")) } })
}

internal fun manualPreview(title: String, url: String, now: Instant) = RadarManualLead.create(title, url, now)

@Composable
internal fun radarManualImport(ar: Boolean, busy: Boolean, save: (OpportunityRecord) -> Unit) {
    var opened by remember { mutableStateOf(false) }
    TextButton(enabled = !busy, modifier = Modifier.why(WhyNot.working(busy)), onClick = { opened = true }) {
        Text(radarText(ar, "إضافة إشارة يدوياً", "Ajouter une piste"))
    }
    if (opened) radarManualScreen(ar, save = { record -> opened = false; save(record) }, close = { opened = false })
}
