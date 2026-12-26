package org.ecangi.agent.iaaa.radar

import org.ecangi.agent.cleanv2.components.announced
import org.ecangi.agent.cleanv2.components.WhyNot
import org.ecangi.agent.cleanv2.components.why
import org.ecangi.agent.cleanv2.tr
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.cleanv2.components.ToolApprovalDialog
import org.ecangi.agent.iaaa.composio.GmailTools
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import java.time.Instant

internal class RadarGmailScreen(private val context: Context, private val coroutine: CoroutineScope,
    private val ar: Boolean) {
    val approval = SessionToolApproval()
    private val runtime = RadarRuntime.get(context)
    var query by mutableStateOf("")
        private set
    private var session: RadarGmailSession? = null
    var alerts by mutableStateOf<AlertList?>(null)
        private set
    var lead by mutableStateOf<OpportunityRecord?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf("")
        private set

    fun edit(value: String) { query = value; session = null; alerts = null; lead = null }

    private fun reader(): JobAlertReader {
        val registry = ModuleRegistry.forApp(context)
        check(registry.isEnabled(RadarModule.ID) && registry.isEnabled("composio"))
        val tools = registry.enabledTools().associate { it.tool.definition.name to it.tool }
        return JobAlertReader(checkNotNull(tools[GmailTools.LIST]), checkNotNull(tools[GmailTools.OPEN]))
    }

    private fun perform(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = ""
        coroutine.launch {
            try { ScreenPolicy.stoppable { action() } }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) {
                message = radarText(ar, "تعذّر الوصول المأذون أو التحقق", "Accès autorisé ou vérification indisponible")
            } finally { busy = false }
        }
    }

    fun list() = perform {
        alerts = null
        lead = null
        val generation = withContext(Dispatchers.IO) { runtime.snapshot().generation }
        val next = RadarGmailSession(approval, generation, query) { runtime.canImport(generation) }
        session = next
        alerts = withContext(next.boundary + next.connector +
            PhoneIntents.Owner(next.query)) { reader().list(next.query) }
        if (alerts == null) message = radarText(ar, "القراءة غير متاحة", "Lecture indisponible")
    }

    fun open(header: AlertHeader) {
        val reading = session ?: return
        perform {
            lead = null
            val account = checkNotNull(reading.boundary.boundAccount())
            lead = withContext(reading.boundary + reading.connector + PhoneIntents.Owner(reading.query)) {
                reader().open(header, account, Instant.now())
            }
            if (lead == null) message = radarText(ar, "لم تُثبت القراءة", "Lecture non confirmée")
        }
    }

    fun save(onImported: () -> Unit) {
        val generation = session?.generation ?: return
        val candidate = lead ?: return
        perform {
            val written = withContext(Dispatchers.IO) { runtime.importLead(generation, candidate) }
            if (written != null) onImported() else message = radarText(ar, "تغيّرت صلاحية الجلسة",
                "Session devenue invalide")
        }
    }
}

@Composable
internal fun radarGmailScreen(ar: Boolean, onImported: () -> Unit, close: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val coroutine = rememberCoroutineScope()
    val view = remember(context, ar) { RadarGmailScreen(context, coroutine, ar) }
    val pending by view.approval.pending.collectAsState()
    AlertDialog(onDismissRequest = close,
        title = { Text(radarText(ar, "تنبيهات Gmail — قراءة فقط", "Alertes Gmail — lecture seule")) },
        text = {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
                gmailList(view, ar)
                view.lead?.let { candidate -> gmailLead(view, candidate, ar, onImported) }
                if (view.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (view.message.isNotEmpty()) Text(view.message, color = MaterialTheme.colorScheme.error, modifier = Modifier.announced())
            }
        }, confirmButton = { TextButton(onClick = close) { Text(radarText(ar, "إغلاق", "Fermer")) } })
    pending?.let { request ->
        ToolApprovalDialog(request, view.approval::decide) { ScreenPolicy.stopAll(byOwner = true) }
    }
}

@Composable
private fun gmailList(view: RadarGmailScreen, ar: Boolean) {
    Text(radarText(ar, "ابحث في حسابك المربوط بنفسك. لا تغيير للبريد ولا إرسال. الاستيراد إشارة غير مؤكدة.",
        "Recherchez dans votre compte connecté. Aucun envoi ni modification. Import non vérifié."))
    OutlinedTextField(view.query, view::edit, enabled = !view.busy, modifier = Modifier.why(WhyNot.working(view.busy)),
        label = { Text(radarText(ar, "استعلام البحث في البريد", "Requête Gmail")) })
    TextButton(enabled = !view.busy && view.query.isNotBlank(), modifier = Modifier.why(WhyNot.first(view.busy to WhyNot.WORKING, view.query.isBlank() to tr("اكتب عبارة البحث أولاً."))), onClick = view::list) {
        Text(radarText(ar, "قراءة القائمة", "Lire la liste"))
    }
    if (view.alerts?.partial == true) Text(radarText(ar, "القائمة جزئية", "Liste partielle"))
    view.alerts?.headers.orEmpty().forEach { header ->
        HorizontalDivider()
        Text(header.subject)
        Text(header.sender)
        TextButton(enabled = !view.busy, modifier = Modifier.why(WhyNot.working(view.busy)), onClick = { view.open(header) }) {
            Text(radarText(ar, "قراءة الإشارة", "Lire la piste"))
        }
    }
}

@Composable
private fun gmailLead(view: RadarGmailScreen, candidate: OpportunityRecord, ar: Boolean, onImported: () -> Unit) {
    HorizontalDivider()
    Text(candidate.notice.title)
    Text(radarText(ar, "إشارة غير موثّقة؛ ليست عرض عمل مؤكداً", "Piste non vérifiée, pas une offre confirmée"))
    Text(candidate.evidence.firstOrNull()?.url.orEmpty())
    TextButton(enabled = !view.busy, modifier = Modifier.why(WhyNot.working(view.busy)), onClick = { view.save(onImported) }) {
        Text(radarText(ar, "حفظ الإشارة محلياً", "Enregistrer la piste"))
    }
}
