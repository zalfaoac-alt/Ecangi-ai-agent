package org.ecangi.agent.cleanv2.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.governance.StrictLocal
import org.ecangi.agent.iaaa.provider.FreeProviderPolicy
import org.ecangi.agent.iaaa.provider.ProviderMode

/** PRC-01, PRC-02: where his data is kept and where it is worked on, as things are set now. */
internal object DataPlaces {
    fun kept(): List<String> = listOf(
        tr("المحادثات والذاكرة والمفاتيح: على هذا الهاتف، مشفّرة."),
        tr("النسخة الاحتياطية: في المجلد الذي تختاره أنت، مشفّرة."))

    fun worked(mode: ProviderMode, mind: String, strictLocal: Boolean): List<String> = listOf(
        when (mode) {
            ProviderMode.FREE_ONLY -> tr("رسالتك وما يلزم للجواب عنها: عند الخدمات المجانية في إعداداتك فقط.")
            ProviderMode.PAID_ONLY -> tr("رسالتك وما يلزم للجواب عنها: عند %s فقط.", mind)
            else -> tr("رسالتك وما يلزم للجواب عنها: عند %s، وإن تعطّل فعند خدمة بديلة من إعداداتك.", mind)
        },
        tr("الصور والتسجيلات والصفحات الممسوحة ضوئياً: عند Google Gemini أو خدمة الصور البديلة في إعداداتك، عندما ترفقها أو توافق."),
        tr("كلامك في الميكروفون: عند خدمة التعرّف على الكلام المثبّتة في هاتفك."),
        if (strictLocal) tr("البحث والتطبيقات المرتبطة: متوقفة، لأن الوضع المحلي الصارم مفعّل.")
        else tr("البحث والتطبيقات المرتبطة: عند الخدمة التي يستعملها الطلب."))
}

@Composable
internal fun dataPlacesEntry() {
    var open by remember { mutableStateOf(false) }
    NavigationDrawerItem(
        label = { Text(tr("أين بياناتك؟")) },
        icon = { Icon(Icons.Default.Info, contentDescription = null) },
        selected = false, modifier = Modifier.testTag("drawer-data-places"),
        onClick = { open = true })
    if (open) dataPlacesDialog { open = false }
}

@Composable
private fun dataPlacesDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val worked by produceState(emptyList<String>()) {
        value = withContext(Dispatchers.IO) {
            DataPlaces.worked(FreeProviderPolicy(context).mode, ModelProviderFactory.mind(context), StrictLocal.on())
        }
    }
    AlertDialog(onDismissRequest = onClose, title = { Text(tr("أين بياناتك؟")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                part(tr("أين تُحفظ"), DataPlaces.kept())
                part(tr("أين تُعالَج"), worked)
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(tr("إغلاق")) } })
}

@Composable
private fun part(title: String, lines: List<String>) {
    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
    lines.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
}
